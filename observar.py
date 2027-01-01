"""Observación local de Minecraft Java en Linux. No requiere root ni modifica el cliente."""
import argparse
import csv
import io
import json
import re
import subprocess
import os
from pathlib import Path
import sys
import time

from anv_report import sensor_metrics
from anv_sensors import Sensors, read


def game_processes(root, uid):
    """Look only at same-user Java processes. Never read launch arguments, tokens or game logs."""
    for proc in root.iterdir():
        if not proc.name.isdecimal():
            continue
        try:
            if proc.stat().st_uid != uid or read(proc/'comm') not in ('java', 'javaw'):
                continue
            if not (proc/'cwd/options.txt').is_file() or not (proc/'cwd/logs/latest.log').is_file():
                continue
            if any(read(p) == 'Render thread' for p in (proc/'task').glob('*/comm')):
                yield proc
        except OSError:
            # Process or thread terminated while the list was being read.
            continue


def choose(processes, pid):
    choices = [p for p in processes if pid is None or p.name == str(pid)]
    if not choices:
        raise ValueError('No se encontró el cliente de Minecraft. Abre un mundo e inténtalo de nuevo.')
    if len(choices) > 1:
        pids = ', '.join(sorted(p.name for p in choices))
        raise ValueError('Varios clientes activos. Indica --pid con uno de estos números · ' + pids)
    return choices[0]


def identity(proc):
    # Field 22 of /proc/<pid>/stat disambiguates a reused PID or thread ID.
    fields = read(proc/'stat').rpartition(') ')[2].split()
    return fields[19] if len(fields) >= 20 else None


def collect(proc, seconds):
    buf = io.StringIO()
    sensors = Sensors(buf)
    sensors.use_process(proc)
    if not sensors.task:
        raise ValueError('El hilo de renderizado ya no está activo.')
    def ids():
        return identity(proc), identity(sensors.task)
    initial = ids()
    if None in initial:
        raise ValueError('No se pudo verificar el proceso del juego.')
    for step in range(seconds + 1):
        if step:
            time.sleep(1)
        if ids() != initial:
            raise ValueError('El cliente terminó o se reinició. Se descartó la serie incompleta.')
        sensors.sample()
    if ids() != initial:
        raise ValueError('El cliente terminó durante el muestreo.')
    buf.seek(0)
    return list(csv.DictReader(buf))


# Only those two i915 event families and the driver startup record. The
# startup marker lets us distinguish a quiet boot from an unreadable journal.
_DISPLAY = r'atomic update failure on pipe'
_RECOVERY = r'gpu hang|gpu reset|resetting (?:chip|(?:[brv]cs|vecs)\d+)|wedged|hangcheck'
_DRIVER = rf'(?i)(?:initialized i915\b|\bi915\b.*(?:{_DISPLAY}|{_RECOVERY}))'


def i915_events():
    """Read the current boot after sampling. Return counts' timestamps, never messages."""
    try:
        run = subprocess.run(['journalctl', '--boot=0', '--quiet', '--no-pager', '_TRANSPORT=kernel',
                              '--grep=' + _DRIVER, '--output=json', '--output-fields=MESSAGE', '--lines=512'],
                             stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=True, timeout=5)
        startup = False
        events = []
        for line in run.stdout.splitlines():
            item = json.loads(line)
            message = item['MESSAGE']
            if not re.search(_DRIVER, message):
                continue
            if re.search(r'initialized i915\b', message, re.I):
                startup = True
                continue
            # Journal receipt time for this boot, microseconds on CLOCK_MONOTONIC.
            stamp = int(item['__MONOTONIC_TIMESTAMP']) * 1000
            field = 'i915_display' if re.search(_DISPLAY, message, re.I) else 'i915_recovery'
            events.append((stamp, field))
        return sorted(events) if startup else None
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError):
        return None


def intervals(rows, events=None):
    """Return relative intervals only, without dates, IDs, paths or system-wide cumulative counters."""
    if len(rows) < 2:
        raise ValueError('Faltan muestras de Linux.')
    start = int(rows[0]['monotonic_ns'])
    fields = ('render_cpu_pct', 'runnable_pct', 'other_cpu_cores', 'cpu_pressure_pct',
              'gpu_render_pct', 'gpu_mhz', 'package_c', 'throttle_ms')
    out = []
    for a,b in zip(rows, rows[1:]):
        delta = int(b['monotonic_ns']) - int(a['monotonic_ns'])
        if delta <= 0:
            raise ValueError('Los tiempos de Linux no están en orden.')
        metrics = sensor_metrics([a,b])
        entry = dict(start_s=round((int(a['monotonic_ns'])-start)/1e9,3), duration_s=round(delta/1e9,3))
        entry.update({k: round(metrics[k],3) if metrics[k] is not None else None for k in fields})
        if events is not None:
            lower, upper = int(a['monotonic_ns']), int(b['monotonic_ns'])
            for field in ('i915_display', 'i915_recovery'):
                entry[field] = sum(key == field and lower <= stamp < upper for stamp, key in events)
        out.append(entry)
    return out


def value(x, unit):
    return 'sin dato' if x is None else f'{x:.2f}'.replace('.', ',') + unit


def summary(rows, data):
    all_time = sensor_metrics(rows)
    lines = []
    for name,key,unit in [
        ('Hilo de renderizado en CPU', 'render_cpu_pct', ' %'),
        ('Hilo listo en espera de CPU', 'runnable_pct', ' %'),
        ('Carga ajena a Minecraft', 'other_cpu_cores', ' núcleos'),
        ('Motor de renderizado del cliente', 'gpu_render_pct', ' %'),
        ('Temperatura del paquete', 'package_c', ' °C')]:
        lines.append(name + ' · ' + value(all_time[key], unit))
    usable = [r for r in data if r['runnable_pct'] is not None]
    if usable:
        peak = max(usable, key=lambda r: r['runnable_pct'])
        lines.append('Mayor espera de CPU en un intervalo · ' + value(peak['runnable_pct'], ' %')
                     + ' desde ' + value(peak['start_s'], ' s')
                     + ' · carga externa ' + value(peak['other_cpu_cores'], ' núcleos'))
    if data and 'i915_display' in data[0]:
        display = sum(r['i915_display'] for r in data)
        recovery = sum(r['i915_recovery'] for r in data)
        lines.append(f'i915 · avisos de pantalla {display} · mensajes de bloqueo o recuperación {recovery}')
        if display or recovery:
            first = next(r for r in data if r['i915_display'] or r['i915_recovery'])
            lines.append('Primer intervalo con aviso desde ' + value(first['start_s'], ' s')
                         + '. El registro es del sistema completo y no identifica al juego como causa.')
    lines.append('Los contadores miden ocupación y espera. No miden FPS ni latencia física.')
    return '\n'.join(lines)


def save(path, data):
    with path.open('x', newline='', encoding='utf-8') as stream:
        writer = csv.DictWriter(stream, fieldnames=list(data[0]))
        writer.writeheader()
        writer.writerows(data)


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('--pid', type=int, help='Solo si tienes varias instancias de Minecraft abiertas')
    args.add_argument('--segundos', type=int, choices=range(5, 301), default=30, metavar='5..300')
    args.add_argument('--i915', action='store_true', help='Cruzar avisos de i915 con los intervalos mediante journalctl')
    args.add_argument('--csv', type=Path, help='Archivo nuevo opcional con los intervalos')
    opt = args.parse_args()
    if sys.platform != 'linux':
        args.exit(1, 'El observador requiere Linux con /proc.\n')
    try:
        if opt.csv and opt.csv.exists():
            raise ValueError('El archivo ya existe. Usa otro nombre para conservarlo.')
        proc = choose(game_processes(Path('/proc'), os.getuid()), opt.pid)
        print(f'Observando durante {opt.segundos} segundos. Vuelve al juego.', flush=True)
        rows = collect(proc, opt.segundos)
        events = i915_events() if opt.i915 else None
        if opt.i915 and events is None:
            print('i915 · sin dato. No se pudo comprobar el registro de este arranque.')
        data = intervals(rows, events)
        print(summary(rows, data))
        if opt.csv:
            save(opt.csv, data)
    except (ValueError,OSError) as error:
        args.exit(1, str(error)+'\n')
    except KeyboardInterrupt:
        args.exit(130, '\nObservación cancelada.\n')


if __name__ == '__main__':
    main()
