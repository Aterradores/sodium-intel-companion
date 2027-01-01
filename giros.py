"""Valida cada giro sintético contra el cronómetro de cuadros del GameTest.

    python -B giros.py --check
    python -B giros.py ../.anv-laboratorio/runs/Giro1
"""
import argparse
from bisect import bisect_left
import csv
import io
import json
import math
from pathlib import Path
from statistics import fmean, median
import sys
import zipfile

from anv_report import measurements

ROOT = Path(__file__).resolve().parent
TIMES = ('due_ns', 'poll_ns', 'handler_ns', 'turned_ns', 'draw_ns', 'submit_ns', 'present_ns')


def schedule(seconds):
    """Same unsigned 32-bit recurrence as MotionProbe, independent of FPS."""
    state, instant = 620363, 0
    while True:
        state = (1664525 * state + 1013904223) & 0xffffffff
        instant += 140_000_000 + state % 77_000_000
        if instant > seconds * 10**9 - 250_000_000:
            return
        yield instant


def queue_markers(timing, polls, queue):
    """Cross-check the current submit and the next frame's observed completion."""
    if len(queue) != len(timing):
        raise ValueError('Registro de cola incompleto')
    times = []
    for i, (frame, row) in enumerate(zip(timing, queue, strict=True)):
        queued = int(row['poll_to_queue_ns'])
        bound = int(row['poll_to_completion_bound_ns'])
        if int(row['frame']) != i + 1 or not int(frame['poll_to_submit_ns']) <= queued <= int(frame['poll_to_present_ns']):
            raise ValueError('Envío Vulkan fuera del cuadro')
        if i == len(timing) - 1:
            if bound != -1:
                raise ValueError('No hay siguiente cuadro para confirmar el último envío')
        else:
            following = polls[i + 1] - polls[i]
            if not (following + int(queue[i + 1]['poll_to_queue_ns']) <= bound <=
                    following + int(timing[i + 1]['poll_to_present_ns'])):
                raise ValueError('Confirmación Vulkan fuera del siguiente cuadro')
        times.append((polls[i] + queued, polls[i] + bound))
    return times


def verify(seconds, timing, events, queue=None):
    if not events or not timing:
        raise ValueError('Faltan cuadros o giros')
    elapsed, polls = 0, []
    for row in timing:
        before, duration = int(row['before_poll_ns']), int(row['frame_ns'])
        if before < 0 or duration <= before or elapsed >= seconds * 10**9:
            raise ValueError('Cuadro incompleto')
        polls.append(elapsed + before)
        elapsed += duration
    if elapsed < seconds * 10**9:
        raise ValueError('Registro incompleto')
    last, prior = 0, 0.0
    for i, (expected, event) in enumerate(zip(schedule(seconds), events, strict=True)):
        frame, dx = int(event['frame']), int(event['delta_x'])
        times = [int(event[k]) for k in TIMES]
        due, poll, handler, turned, draw, submit, present = times
        if due != expected or dx != (-12 if i % 2 else 12):
            raise ValueError('Secuencia distinta')
        if frame <= last or frame > len(timing) or frame - 1 != bisect_left(polls, due):
            raise ValueError('No corresponde al primer cuadro disponible')
        row = timing[frame - 1]
        if times != sorted(times) or poll != polls[frame - 1] or (
                submit - poll != int(row['poll_to_submit_ns']) or
                present - poll != int(row['poll_to_present_ns'])):
            raise ValueError('El tiempo del giro difiere del registro del cuadro')
        y0, y1, camera = (float(event[k]) for k in ('prior_yaw', 'player_yaw', 'camera_yaw'))
        if (not all(math.isfinite(y) for y in (y0, y1, camera)) or abs(y0 - prior) > .001 or
                (y1 - y0) * dx <= .01 or abs(camera - y1) > .001):
            raise ValueError('El giro no coincide con la cámara al dibujar el mundo')
        last, prior = frame, y1

    def delta(a, b):
        return [(int(r[b + '_ns']) - int(r[a + '_ns'])) / 1e6 for r in events]

    def metrics(prefix, values):
        return {prefix + '_' + key + '_ms': round(val, 5) for key, val in (
            ('mean', fmean(values)), ('median', median(values)),
            ('p95', sorted(values)[math.ceil(.95 * len(values)) - 1]), ('max', max(values)))}

    extra = {}
    if queue is not None:
        markers = queue_markers(timing, polls, queue)
        for column, key in enumerate(('queue', 'completion_bound')):
            for start in ('due', 'handler'):
                offsets = []
                for event in events:
                    frame = int(event['frame'])
                    if frame == len(markers):
                        raise ValueError('Falta confirmar el cuadro del giro')
                    offsets.append((markers[frame - 1][column] - int(event[start + '_ns'])) / 1e6)
                extra.update(metrics(start + '_' + key, offsets))

    return dict(events=len(events), **metrics('due_present', delta('due', 'present')),
                **metrics('handler_present', delta('handler', 'present')),
                **metrics('handler_draw', delta('handler', 'draw')),
                **metrics('handler_turned', delta('handler', 'turned')),
                **metrics('due_poll', delta('due', 'poll')), **extra)


def summary(folder):
    conf = json.loads((folder/'run.json').read_text())
    if not conf.get('motion') or conf['sweep']:
        raise ValueError('Se esperaba una prueba con --motion')
    return dict(name=folder.name, scene=conf['scene'], mode=conf['spec'].split(':')[1],
                version=conf.get('version') or 'control',
                **verify(conf['seconds'], measurements(folder/'timing.csv'), measurements(folder/'motion.csv'),
                         measurements(folder/'queue.csv') if (folder/'queue.csv').is_file() else None))


def archive_rows(path):
    rows = []
    with zipfile.ZipFile(path) as z:
        for group in json.loads(z.read('index.json'))['groups']:
            for name in group['runs']:
                folder = zipfile.Path(z, 'runs/' + name + '/')
                mode = json.loads((folder/'run.json').read_text()).get('motion', False)
                if mode != (folder/'motion.csv').is_file():
                    raise ValueError('Incoherencia en el índice de giros')
                if mode:
                    rows.append(summary(folder))
    if not rows:
        raise ValueError('Sin pruebas de giros en el archivo')
    return rows


def as_csv(rows):
    text = io.StringIO(newline='')
    writer = csv.DictWriter(text, fieldnames=dict.fromkeys(k for row in rows for k in row), lineterminator='\n')
    writer.writeheader()
    writer.writerows(rows)
    return text.getvalue()


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--check', action='store_true', help='Verificar giros.csv con mediciones.zip')
    cli.add_argument('carpetas', type=Path, nargs='*', help='Pasadas con --motion')
    args = cli.parse_args()
    if args.check and args.carpetas:
        cli.error('Elige --check o las carpetas de medición')
    data = [summary(p) for p in args.carpetas] if args.carpetas else archive_rows(ROOT/'mediciones.zip')
    if args.check:
        if (ROOT/'giros.csv').read_text() != as_csv(data):
            raise SystemExit('Hay diferencias en giros.csv')
        print(f'OK · {len(data)} pasadas · {sum(r["events"] for r in data)} giros sintéticos verificados')
    else:
        sys.stdout.write(as_csv(data))
