"""Coteja los peores cuadros con las pausas de Java y las muestras de Linux.

    python -B tramos.py --check
    python -B tramos.py --pasada U3N > segundos.csv

Los tiempos están en ms desde el inicio de la medición de cada cliente.
"""
import argparse
import csv
import json
import sys
import zipfile
from bisect import bisect_right
from pathlib import Path

from anv_report import measurements, pauses, samples, sensor_metrics

BASE = Path(__file__).resolve().parent
START_TAG = '<script type="application/json" id="history">'
FIELDS = ('count', 'p50_ms', 'worst_ms', 'frame_no', 'begin_ms', 'pre_poll_ms', 'poll_present_ms',
          'wait_ms', 'acquire_ms', 'present_ms', 'gc_overlap_ms', 'sensor_begin_ms', 'sensor_end_ms',
          'runnable_pct', 'other_cpu_cores', 'gpu_render_pct', 'gpu_mhz', 'package_c')


def ms(ns):
    return None if ns < 0 else round(ns / 1e6, 5)


def sections(timing, linux, events, seconds):
    """Assign frames by start, measuring GC overlap only for the worst frame.

    The Linux row is the interval containing its start, never an extrapolation
    at either edge. Sensor samples in the export already use relative times.
    """
    start = 0
    bins = [[] for _ in range(seconds)]
    for number, row in enumerate(timing, 1):
        duration = int(row['frame_ns'])
        if start >= seconds * 10**9 or duration <= 0:
            raise ValueError('Duración de la prueba incoherente')
        bins[start // 10**9].append((duration, number, start, row))
        start += duration
    if start < seconds * 10**9:
        raise ValueError('Ventana incompleta')
    readings = [int(r['monotonic_ns']) for r in linux]
    if any(b <= a for a, b in zip(readings, readings[1:])) or any(not 0 <= r <= start for r in readings):
        raise ValueError('Intervalo de sensores fuera de la ventana')
    spans = sorted((int(e['begin_ns']), int(e['end_ns'])) for e in events or [])
    if any(b < 0 or b > e or e > start for b, e in spans):
        raise ValueError('Pausa de Java fuera de la ventana')
    result = []
    for items in bins:
        if not items:
            result.append([0] + [None] * (len(FIELDS) - 1))
            continue
        duration, number, begin, row = max(items, key=lambda p: p[0])
        p50 = sorted(item[0] for item in items)[(len(items) - 1) // 2]
        # Do not double count overlapping or nested pause reports.
        overlap = 0
        last = begin
        for left, right in spans:
            overlap += max(0, min(begin + duration, right) - max(left, last))
            last = max(last, right)
        slot = [len(items), ms(p50), ms(duration), number, ms(begin)]
        for key in ('before_poll_ns', 'poll_to_present_ns', 'wait_ns', 'acquire_ns', 'present_ns'):
            slot.append(ms(int(row[key])))
        slot.append(ms(overlap) if events is not None else None)
        i = bisect_right(readings, begin) - 1
        if 0 <= i < len(readings) - 1:
            slot.extend((ms(readings[i]), ms(readings[i + 1])))
            metrics = sensor_metrics(linux[i:i+2])
            for key in FIELDS[len(slot):]:
                x = metrics[key]
                slot.append(None if x is None else round(x, 4))
        else:
            slot.extend([None] * (len(FIELDS) - len(slot)))
        result.append(slot)
    return result


def dataset(path):
    records = {}
    with zipfile.ZipFile(path) as z:
        info = json.loads(z.read('index.json'))
        for group in info['groups']:
            for name in group['runs']:
                if name in records:
                    raise ValueError('Pasada repetida')
                folder = zipfile.Path(z, 'runs/' + name + '/')
                c = json.loads((folder/'run.json').read_text())
                timing = measurements(folder/'timing.csv')
                by_second = sections(timing, samples(folder), pauses(folder), c['seconds'])
                if sum(a[0] for a in by_second) != len(timing):
                    raise ValueError('Se perdieron cuadros')
                if max(a[2] or 0 for a in by_second) != ms(max(int(r['frame_ns']) for r in timing)):
                    raise ValueError('Cuadro más lento incoherente')
                records[name] = dict(group=group['id'], scene=c['scene'], moving=c['sweep'],
                                     gc=c.get('gc_mode','default'), series=by_second)
    return dict(fields=list(FIELDS), runs=records, pairs=[
        [p['pair'], p['classification'], p['order']] for p in info['pairs']])


def verify(root):
    computed = dataset(root/'mediciones.zip')
    text = (root/'tirones.html').read_text(encoding='utf-8')
    payload = text.split(START_TAG, 1)[1].split('</script>', 1)[0]
    if computed != json.loads(payload):
        raise ValueError('Los datos de la página no coinciden con el ZIP')
    overview = {r['name']: r for r in measurements(root/'pasadas.csv')}
    if computed['runs'].keys() != overview.keys():
        raise ValueError('Pasadas distintas en el ZIP y el CSV')
    frames = 0
    for name, values in computed['runs'].items():
        slots = values['series']
        count = sum(s[0] for s in slots)
        peak = max(s[2] or 0 for s in slots)
        if count != int(overview[name]['frames']) or abs(peak - float(overview[name]['max_ms'])) > .000051:
            raise ValueError('Pasada incoherente · ' + name)
        frames += count
    print(f'OK · {len(overview)} pasadas · {frames} cuadros agrupados por segundo')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--directorio', type=Path, default=BASE, help='Carpeta que contiene la entrega con mediciones.zip')
    flags = cli.add_mutually_exclusive_group(required=True)
    flags.add_argument('--check', action='store_true')
    flags.add_argument('--pasada', help='Nombre de una pasada de pasadas.csv')
    options = cli.parse_args()
    if options.check:
        verify(options.directorio)
    else:
        runs = dataset(options.directorio/'mediciones.zip')['runs']
        if options.pasada not in runs:
            cli.error('Elige una pasada del archivo pasadas.csv')
        out = csv.writer(sys.stdout, lineterminator='\n')
        out.writerow(('second', *FIELDS))
        for index, values in enumerate(runs[options.pasada]['series']):
            out.writerow((index, *values))
