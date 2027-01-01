"""Recompute per-run metrics from timing.csv and optional Linux counters.

python anv_report.py runs/Ref runs/New > comparison.csv
No dependency outside the Python standard library. No frame is trimmed.
"""
import argparse
import csv
import json
import math
import re
import sys
from pathlib import Path
from statistics import fmean, median


def measurements(path):
    with path.open(newline='') as f:
        return list(csv.DictReader(f))


def event_tails(intervals):
    """Exact p95 and p99 in ms for a continuous, uniform arrival process.

    An inter-poll gap contributes one unit of density from the next poll's
    latency to that latency plus the gap. Integrate all active intervals in
    timestamp order, keeping ranks as integer hundredths of a nanosecond.
    """
    ends = []
    total = 0
    for latency, gap in intervals:
        ends.extend(((latency, 1), (latency + gap, -1)))
        total += gap
    ends.sort()
    active = elapsed = prior = 0
    targets = [95 * total, 99 * total]
    result = []
    for now, delta in ends:
        following = elapsed + active * (now - prior)
        while active and targets[len(result)] <= 100 * following:
            result.append((prior + (targets[len(result)] - 100 * elapsed) / (100 * active)) / 1e6)
            if len(result) == 2:
                return tuple(result)
        prior, elapsed = now, following
        active += delta
    raise ValueError('No usable event intervals')


def frame_metrics(rows):
    """Times in ns. The latency model assumes events arrive uniformly in time.

    With b[i] = time between previous frame end and this poll, the interval
    between polls is d[i] = frame[i-1] + b[i] - b[i-1]. Each event waits
    on average d[i]/2 for the next poll, plus that frame's poll-to-present
    duration. Weight each interval by d[i], never by the number of frames.
    This is a client-side estimate. It has no GPU scanout or display timestamps.
    """
    frames = [int(r['frame_ns']) for r in rows]
    if len(rows) < 2 or min(frames) <= 0:
        raise ValueError('Missing or non-positive frame times')
    # Reject a poll or present attributed to a different frame, even if it is
    # monotonic. -1 in all four columns is the probe's missing marker.
    for dt, row in zip(frames, rows):
        marks = tuple(int(row[key]) for key in ('before_poll_ns', 'poll_to_submit_ns',
                                               'present_ns', 'poll_to_present_ns'))
        if marks == (-1, -1, -1, -1):
            continue
        start, submit, present, latency = marks
        if min(marks) < 0 or start + latency > dt or submit + present > latency:
            raise ValueError('Out-of-order frame markers')
    ordered = sorted(frames)

    def ms(column):
        values = [int(r[column]) for r in rows if int(r[column]) >= 0]
        return median(values) / 1e6 if values else None

    def p(q):
        return ordered[math.ceil(q * len(rows)) - 1] / 1e6

    gaps = []
    event_intervals = []
    weighted = 0
    for prev, curr in zip(rows, rows[1:]):
        b0 = int(prev['before_poll_ns'])
        b1 = int(curr['before_poll_ns'])
        lat = int(curr['poll_to_present_ns'])
        if min(b0, b1, lat) < 0:
            continue
        gap = int(prev['frame_ns']) + b1 - b0
        if gap <= 0:
            raise ValueError('Non-monotonic events')
        gaps.append(gap)
        event_intervals.append((lat, gap))
        weighted += gap * (gap / 2 + lat)
    if len(gaps) < 0.98 * (len(rows)-1):
        raise ValueError('Insufficient matched events')
    p95_event, p99_event = event_tails(event_intervals)
    return dict(frames=len(rows), seconds=sum(frames) / 1e9, fps=1e9 / fmean(frames),
                low1_fps=1e9 / fmean(ordered[-math.ceil(.01 * len(rows)):]),
                p50_ms=p(.5), p98_ms=p(.98), p99_ms=p(.99), p995_ms=p(.995), max_ms=ordered[-1] / 1e6,
                over50=sum(t > 50e6 for t in frames), over100=sum(t > 100e6 for t in frames),
                poll_present_ms=ms('poll_to_present_ns'), poll_submit_ms=ms('poll_to_submit_ns'),
                wait_ms=ms('wait_ns'), acquire_ms=ms('acquire_ns'), present_ms=ms('present_ns'),
                before_poll_ms=ms('before_poll_ns'), intervals=len(gaps),
                poll_gap_p98_ms=sorted(gaps)[math.ceil(.98 * len(gaps))-1] / 1e6,
                poll_gap_max_ms=max(gaps) / 1e6,
                model_event_present_mean_ms=weighted / sum(gaps) / 1e6,
                model_event_present_p95_ms=p95_event, model_event_present_p99_ms=p99_event)


def window_from_log(text):
    window = re.search(r'END frames=.* first=(\d+) last=(\d+)', text)
    if not window:
        raise ValueError('Missing measurement window')
    return tuple(map(int, window.groups()))


def parse_pauses(text):
    """HotSpot logs the end of each pause. Use the same monotonic clock as FrameProbe on Linux."""
    start, end = window_from_log(text)
    pattern = r'^\[(\d+)ns\] GC\(\d+\) (?:[YyOo]: )?Pause [^\n]+? ([\d.]+)ms\s*$'
    pauses = []
    for stamp, ms in re.findall(pattern, text, re.M):
        finish = int(stamp)
        begin = finish - round(float(ms) * 1e6)
        if finish > start and begin < end:
            pauses.append(dict(begin_ns=max(begin, start)-start, end_ns=min(finish, end)-start))
    return pauses


def pauses(folder):
    if (folder/'gc.csv').exists():
        return measurements(folder/'gc.csv')
    if (folder/'gradle.log').exists():
        text = (folder/'gradle.log').read_text(errors='replace')
        if re.search(r'^\[\d+ns\] GC\(\d+\) (?:[YyOo]: )?Pause ', text, re.M):
            return parse_pauses(text)
    return None


def gc_metrics(timing, events):
    """Report coincident long frames separately. Do not exclude them from FPS or percentiles."""
    if events is None:
        return dict(gc_pauses=None, gc_ms=None, over50_with_gc=None)
    spans = [(int(r['begin_ns']), int(r['end_ns'])) for r in events]
    t = overlaps = 0
    for row in timing:
        dt = int(row['frame_ns'])
        if dt > 50_000_000 and any(b < t + dt and e > t for b, e in spans):
            overlaps += 1
        t += dt
    if any(b < 0 or e < b or e > t for b, e in spans):
        raise ValueError('GC interval outside measurement window')
    return dict(gc_pauses=len(spans), gc_ms=sum(e-b for b, e in spans)/1e6, over50_with_gc=overlaps)


def samples(folder):
    if (folder/'sensors.csv').exists():
        return measurements(folder/'sensors.csv')
    if not (folder/'thermal.csv').exists():
        return []
    text = (folder/'gradle.log').read_text(errors='replace')
    start, end = window_from_log(text)
    return [r for r in measurements(folder/'thermal.csv') if start < int(r['monotonic_ns']) < end]


def sensor_metrics(rows):
    """Counters are deltas between the first and last complete one-second observations."""
    def mean(key, factor=1):
        values = [int(r[key]) for r in rows if r.get(key) not in (None, '')]
        return factor * fmean(values) if values else None

    def diff(key):
        if len(rows) < 2 or any(r.get(key) in (None, '') for r in (rows[0], rows[-1])):
            return None
        delta = int(rows[-1][key]) - int(rows[0][key])
        return delta if delta >= 0 else None

    dt = diff('monotonic_ns')

    def percent(key, scale=1):
        delta = diff(key)
        return 100 * scale * delta / dt if dt and delta is not None else None

    busy, proc, hz = diff('cpu_busy_ticks'), diff('process_ticks'), mean('clock_ticks')
    slices = diff('render_timeslices')
    return dict(samples=len(rows), package_c=mean('package_mC', .001), gpu_mhz=mean('gpu_MHz'),
                throttle_count=diff('package_throttle_count'), throttle_ms=diff('package_throttle_ms'),
                render_slices_per_s=1e9*slices/dt if dt and slices is not None else None,
                gpu_render_pct=percent('drm_render_ns'), render_cpu_pct=percent('render_cpu_ns'),
                runnable_pct=percent('render_runnable_ns'), cpu_pressure_pct=percent('cpu_pressure_us', 1000),
                other_cpu_cores=(busy-proc)*1e9/hz/dt if dt and hz and busy is not None and proc is not None else None)


def interval_metrics(sensor_rows, timing, start=0):
    """Look for brief bursts hidden by a run average. Never remove a frame.

    Match each frame once by start time. Drop neither slow frames nor partially
    sampled edge intervals from the main statistics. Only use complete sensor
    intervals here, and report coverage. An overlap is not proof of causation.
    """
    fields = ('observed_pct', 'peak_other_cores', 'peak_runnable_pct',
              'over2cores_s', 'slow1_sampled', 'slow1_over2cores')
    if len(sensor_rows) < 2 or not timing:
        return dict.fromkeys(fields)
    durations = [int(r['frame_ns']) for r in timing]
    slow = set(sorted(range(len(durations)), key=durations.__getitem__, reverse=True)
               [:math.ceil(len(durations) * .01)])
    peak = runnable = None
    busy = observed = matched = overlaps = index = 0
    t = start
    end = t + sum(durations)
    for a, b in zip(sensor_rows, sensor_rows[1:]):
        left, right = int(a['monotonic_ns']), int(b['monotonic_ns'])
        if not start <= left < right <= end:
            raise ValueError('Sensor interval outside recording or not monotonic')
        metrics = sensor_metrics([a, b])
        cores = metrics['other_cpu_cores']
        wait = metrics['runnable_pct']
        if wait is not None:
            runnable = wait if runnable is None else max(runnable, wait)
        if cores is None:
            continue
        peak = cores if peak is None else max(peak, cores)
        observed += right-left
        if cores > 2:
            busy += right-left
        while index < len(durations) and t < right:
            if t >= left and index in slow:
                matched += 1
                if cores > 2:
                    overlaps += 1
            t += durations[index]
            index += 1
    if not observed:
        return dict.fromkeys(fields)
    return dict(observed_pct=observed*100/(end-start), peak_other_cores=peak,
                peak_runnable_pct=runnable, over2cores_s=busy/1e9,
                slow1_sampled=matched, slow1_over2cores=overlaps)


def allocation_metrics(counter, timing):
    """Allocated Java heap bytes on two specific thread roles. Exclude native and retained memory."""
    def read(key):
        if counter is None or counter.get(key) in (None, ''):
            return None
        value = int(counter[key])
        if value < 0:
            raise ValueError('Negative allocation counter')
        return value

    render = read('render_bytes')
    cull = read('cull_bytes')
    divisor = timing['frames'] * 1024
    combined = render + cull if render is not None and cull is not None else None
    return dict(cull_threads=read('cull_threads'),
                render_alloc_kib_frame=render/divisor if render is not None else None,
                cull_alloc_kib_frame=cull/divisor if cull is not None else None,
                render_cull_kib_frame=combined/divisor if combined is not None else None,
                render_cull_mib_s=combined/(1024**2*timing['seconds']) if combined is not None else None,
                cull_alloc_mib_s=cull/(1024**2*timing['seconds']) if cull is not None else None)


def report(folder):
    params = json.loads((folder/'run.json').read_text())
    rows = measurements(folder/'timing.csv')
    timing = frame_metrics(rows)
    # The probe stops at the first completed frame reaching the requested time.
    window_ns = sum(int(r['frame_ns']) for r in rows)
    if not window_ns - int(rows[-1]['frame_ns']) < params['seconds'] * 10**9 <= window_ns:
        raise ValueError('Recording length mismatch for ' + folder.name)
    parked = pct = batches = changes = None
    if params.get('updates'):
        updates = measurements(folder/'updates.csv')[0]
        batches, changes = int(updates['batches']), int(updates['blocks'])
        if batches < 1 or changes != batches * 8 or batches != params.get('expected_batches', batches):
            raise ValueError('Incomplete terrain stress case')
    if (folder/'pacing.csv').exists():
        counter = measurements(folder/'pacing.csv')[0]
        total, nanos = int(counter['frames_parked']), int(counter['park_ns'])
        if (total < 0 or total > timing['frames'] or nanos < 0 or nanos > window_ns
                or (total == 0) != (nanos == 0)
                or (total and (params['cap'] < 260 or params.get('vsync')))):
            raise ValueError('Invalid input pacing counter')
        pct = 100 * total / timing['frames']
        parked = nanos / total / 1e6 if total else 0
    allocations = folder/'allocations.csv'
    snapshot = measurements(allocations)[0] if allocations.exists() else None
    kernel = samples(folder)
    # Exported clocks are relative to the start of measurement.
    start = 0 if not kernel or (folder/'sensors.csv').exists() else window_from_log(
        (folder/'gradle.log').read_text(errors='replace'))[0]
    row = dict(name=folder.name, version=params.get('version') or 'control',
               scene=params['scene'], gc_mode=params.get('gc_mode', 'default'), desktop=params.get('desktop', False), sweep=params.get('sweep', False),
               motion=params.get('motion', False),
               vsync=params.get('vsync', False), updates=params.get('updates', False), cap=params['cap'],
               distance=params['distance'], mode=params['spec'].split(':', 1)[1],
               batches=batches, changed_blocks=changes, jfr=params.get('jfr', False),
               audit_cpu=params.get('audit_cpu', False),
               **timing, parked_pct=pct, park_mean_ms=parked, **sensor_metrics(kernel),
               **interval_metrics(kernel, rows, start),
               **gc_metrics(rows, pauses(folder)), **allocation_metrics(snapshot, timing))
    return {k: (round(v, 4) if isinstance(v, float) else v) for k, v in row.items()}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folders', type=Path, nargs='+', metavar='RUN')
    args = parser.parse_args()
    rows = [report(folder) for folder in args.folders]
    writer = csv.DictWriter(sys.stdout, fieldnames=rows[0].keys(), lineterminator='\n')
    writer.writeheader()
    writer.writerows(rows)
