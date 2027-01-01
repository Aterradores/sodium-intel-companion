import unittest
import json
from pathlib import Path
import tempfile

from anv_report import allocation_metrics, frame_metrics, gc_metrics, parse_pauses, sensor_metrics, report, interval_metrics


def row(ms, before=1):
    return dict(frame_ns=ms*10**6, before_poll_ns=before*10**6, poll_to_present_ns=(ms-before)*10**6,
                poll_to_submit_ns=2*10**6, wait_ns=0, acquire_ns=0, present_ns=0)


class ReportTests(unittest.TestCase):
    def test_moving_poll_changes_age_without_changing_fps(self):
        reference = frame_metrics([row(32)]*20)
        paced = frame_metrics([row(32, 16)]*20)
        self.assertEqual(reference['fps'], paced['fps'])
        self.assertEqual(reference['poll_gap_p98_ms'], paced['poll_gap_p98_ms'])
        self.assertEqual(47, reference['model_event_present_mean_ms'])
        self.assertEqual(32, paced['model_event_present_mean_ms'])

    def test_uniform_event_weighting_uses_actual_intervals(self):
        data = frame_metrics([row(12, 3), row(20, 1), row(60, 11)])
        # Two successive gaps of 10 ms and 30 ms. The second receives 3x the weight.
        self.assertEqual((10*(5+19) + 30*(15+49))/40, data['model_event_present_mean_ms'])
        self.assertEqual(data['poll_gap_p98_ms'], 30)
        self.assertEqual(data['p995_ms'], 60)
        self.assertEqual(data['low1_fps'], 1000/60)
        self.assertEqual(data['over50'], 1)

    def test_uniform_event_tail_counts_gaps_instead_of_frames(self):
        # 10 ms in [19,29] and 30 ms in [49,79]. The empty interval has zero density.
        data = frame_metrics([row(12, 3), row(20, 1), row(60, 11)])
        self.assertAlmostEqual(77, data['model_event_present_p95_ms'])
        self.assertAlmostEqual(78.6, data['model_event_present_p99_ms'])

    def test_uniform_event_tail_handles_overlaps_and_ties(self):
        # [9,19] + [9,19] + [10,20] puts 29 of 30 ms in or below the triple overlap.
        data = frame_metrics([row(10), row(10), row(10), row(11)])
        self.assertAlmostEqual(19 - .5/3, data['model_event_present_p95_ms'])
        self.assertAlmostEqual(19.7, data['model_event_present_p99_ms'])
        paced = frame_metrics([row(32, 16)]*100)
        self.assertAlmostEqual(16+.99*32, paced['model_event_present_p99_ms'])

    def test_reject_missing_markers(self):
        with self.assertRaises(ValueError):
            frame_metrics([row(16), row(16, -1)])
        with self.assertRaises(ValueError):
            frame_metrics([row(16), row(0)])

    def test_reject_markers_from_different_frames(self):
        for field, value in [('poll_to_present_ns', 16_000_000), ('poll_to_submit_ns', 16_000_000),
                             ('present_ns', 14_000_000), ('before_poll_ns', -1)]:
            broken = row(16)
            broken[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                frame_metrics([row(16)] * 100 + [broken])

    def test_real_zero_counter_is_not_missing(self):
        counters = sensor_metrics([dict(monotonic_ns=0, render_runnable_ns=0, package_throttle_count=0),
                                   dict(monotonic_ns=100, render_runnable_ns=0, package_throttle_count=1)])
        self.assertEqual(0, counters['runnable_pct'])
        self.assertEqual(1, counters['throttle_count'])
        self.assertEqual(0, allocation_metrics(dict(cull_bytes=0), dict(frames=10, seconds=1))['cull_alloc_kib_frame'])

    def test_report_accepts_only_one_complete_window_and_real_pacing_totals(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            params = dict(scene='bare', cap=260, distance=6, spec='run:AUTO', seconds=1,
                          updates=True, expected_batches=3)
            (folder/'run.json').write_text(json.dumps(params))
            import csv
            with (folder/'timing.csv').open('w', newline='') as f:
                writer = csv.DictWriter(f, fieldnames=list(row(10)))
                writer.writeheader()
                writer.writerows([row(10)] * 100)
            (folder/'updates.csv').write_text('batches,blocks\n3,24\n')
            def write_pacing(values):
                (folder/'pacing.csv').write_text('frames_parked,park_ns\n' + values + '\n')
            write_pacing('50,50000000')
            self.assertEqual(1, report(folder)['park_mean_ms'])
            for invalid in ('0,10', '1,0', '101,100', '1,-10', '1,1000000001'):
                write_pacing(invalid)
                with self.assertRaises(ValueError):
                    report(folder)
            write_pacing('0,0')
            (folder/'updates.csv').write_text('batches,blocks\n2,16\n')
            with self.assertRaises(ValueError):
                report(folder)
            (folder/'updates.csv').write_text('batches,blocks\n3,24\n')
            for length in (2, .99):
                (folder/'run.json').write_text(json.dumps(dict(params, seconds=length)))
                with self.assertRaises(ValueError):
                    report(folder)

    def test_short_cpu_burst_and_frame_start_alignment(self):
        data = [row(10) for i in range(99)]
        data.extend([row(20), row(10), row(30)])
        # Full 1050 ms window. A 500 ms high-load interval contains the
        # beginning of the 20 ms frame, which extends beyond its right edge.
        start = 100_000_000_000
        sensors = [dict(monotonic_ns=start+s*10**6, cpu_busy_ticks=ticks, process_ticks=0,
                        clock_ticks=100, render_runnable_ns=queue)
                   for s,ticks,queue in [(0,0,0),(500,100,0),(1000,300,100_000_000),(1050,300,100_000_000)]]
        result = interval_metrics(sensors, data, start)
        self.assertEqual(100, result['observed_pct'])
        self.assertEqual(4, result['peak_other_cores'])
        self.assertEqual(20, result['peak_runnable_pct'])
        self.assertEqual(.5, result['over2cores_s'])
        self.assertEqual(2, result['slow1_sampled'])
        self.assertEqual(1, result['slow1_over2cores'])
        self.assertEqual(1, interval_metrics(sensors[:3], data, start)['slow1_sampled'])
        with self.assertRaises(ValueError):
            interval_metrics(sensors[::-1], data, start)

    def test_missing_cpu_samples_are_not_quiet_intervals(self):
        rows = [row(10)] * 300
        counters = [dict(monotonic_ns=0), dict(monotonic_ns=10**9)]
        self.assertIsNone(interval_metrics(counters, rows)['over2cores_s'])
        self.assertIsNone(interval_metrics([], rows)['peak_other_cores'])

    def test_optional_kernel_counters(self):
        self.assertIsNone(sensor_metrics([])['runnable_pct'])
        data = sensor_metrics([dict(monotonic_ns=10, render_cpu_ns=5, render_runnable_ns=4),
                               dict(monotonic_ns=110, render_cpu_ns=60, render_runnable_ns=9)])
        self.assertEqual(55, data['render_cpu_pct'])
        self.assertEqual(5, data['runnable_pct'])
        self.assertIsNone(data['other_cpu_cores'])
        self.assertIsNone(data['gpu_render_pct'])
        self.assertIsNone(data['throttle_count'])

    def test_scheduler_and_thermal_counters_use_deltas(self):
        data = sensor_metrics([
            dict(monotonic_ns=100, render_timeslices=50, package_throttle_count=8, package_throttle_ms=60),
            dict(monotonic_ns=2_000_000_100, render_timeslices=150, package_throttle_count=8, package_throttle_ms=60)])
        self.assertEqual(50, data['render_slices_per_s'])
        self.assertEqual(0, data['throttle_count'])
        self.assertEqual(0, data['throttle_ms'])

    def test_gc_clock_and_clipping(self):
        log = """[100000000ns] GC(2) Pause Young (Normal) 3M->1M(8M) 50.000ms
[108000000ns] GC(3) Pause Remark 4M->2M(8M) 12.000ms
[172000000ns] GC(4) Concurrent Mark 31.004ms
[218000000ns] GC(4) Pause Young (Mixed) 4M->2M(8M) 21.000ms
END frames=2 elapsed=110000000 ns first=100000000 last=210000000
"""
        pauses = parse_pauses(log)
        self.assertEqual([dict(begin_ns=0, end_ns=8_000_000), dict(begin_ns=97_000_000, end_ns=110_000_000)], pauses)
        self.assertEqual(dict(gc_pauses=2, gc_ms=21, over50_with_gc=1), gc_metrics([row(50), row(60)], pauses))

    def test_zgc_young_and_old_pauses_exclude_concurrent_intervals(self):
        log = """[109798434967521ns] Using The Z Garbage Collector
[109798876788827ns] GC(0) Y: Pause Mark Start 0.014ms
[109798883713154ns] GC(0) Y: Pause Mark End 0.017ms
[109798887319986ns] GC(0) Y: Pause Relocate Start 0.014ms
[109798900445807ns] GC(0) Y: Pause Mark Start (Major) 0.018ms
[109798918369685ns] GC(0) O: Pause Mark End 0.019ms
[109798919672836ns] GC(0) O: Concurrent Relocate 1.019ms
END frames=2 elapsed=1000000000 ns first=109798000000000 last=109799000000000
"""
        events = parse_pauses(log)
        self.assertEqual(len(events), 5)
        self.assertEqual(82000, sum(r['end_ns']-r['begin_ns'] for r in events))

    def test_zgc_minor_cycle_lowercase_markers_and_pause_detection(self):
        log = """[121025260229698ns] GC(5) y: Pause Mark Start 0.009ms
[121025263522606ns] GC(5) y: Concurrent Mark 3.291ms
[121026506554461ns] GC(5) y: Pause Mark End 0.014ms
[121026660879133ns] GC(5) y: Pause Relocate Start 0.012ms
END frames=200 elapsed=2000000000 ns first=121025000000000 last=121027000000000
"""
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder/'gradle.log').write_text(log)
            from anv_report import pauses
            spans = pauses(folder)
            self.assertEqual(len(spans), 3)
            self.assertEqual(35000, sum(r['end_ns']-r['begin_ns'] for r in spans))

    def test_gc_missing_distinct_from_no_pause(self):
        self.assertIsNone(gc_metrics([row(60)], None)['gc_ms'])
        self.assertEqual(0, gc_metrics([row(60)], [])['gc_ms'])
        with self.assertRaises(ValueError):
            gc_metrics([row(51)], [dict(begin_ns=1, end_ns=52_000_000)])

    def test_allocation_counters_use_frames_and_time(self):
        timer = dict(frames=1024, seconds=2)
        snapshot = dict(render_bytes='1048576', cull_threads='1', cull_bytes='2097152')
        values = allocation_metrics(snapshot, timer)
        self.assertEqual(1, values['render_alloc_kib_frame'])
        self.assertEqual(2, values['cull_alloc_kib_frame'])
        self.assertEqual(1, values['cull_alloc_mib_s'])
        self.assertEqual(3, values['render_cull_kib_frame'])
        self.assertEqual(1.5, values['render_cull_mib_s'])
        self.assertIsNone(allocation_metrics(dict(render_bytes='1024'), timer)['render_cull_kib_frame'])
        self.assertIsNone(allocation_metrics(None, timer)['render_alloc_kib_frame'])
        self.assertIsNone(allocation_metrics(dict(cull_bytes=''), timer)['cull_alloc_mib_s'])
        self.assertEqual(0, allocation_metrics(dict(cull_bytes='0'), timer)['cull_alloc_mib_s'])
        with self.assertRaises(ValueError):
            allocation_metrics(dict(render_bytes='-1'), timer)


if __name__ == '__main__':
    unittest.main()
