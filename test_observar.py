import io
import json
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from anv_sensors import Sensors
from observar import choose, collect, game_processes, identity, i915_events, intervals, save, summary


class ObserverTests(unittest.TestCase):
    def setUp(self):
        root = TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.root = Path(root.name)

    def game(self, pid):
        proc = self.root/str(pid)
        for folder in ('cwd/logs', 'task/1', 'task/2', 'fdinfo'):
            (proc/folder).mkdir(parents=True)
        (proc/'comm').write_text('java')
        (proc/'cwd/logs/latest.log').touch()
        (proc/'cwd/options.txt').touch()
        for name in ('1','2'):
            t = proc/'task'/name
            (t/'comm').write_text('Render thread')
            (t/'schedstat').write_text(f'{name}0 20 30')
        for p in [proc, proc/'task/2']:
            (p/'stat').write_text('10 (Client (main)) S ' + '0 '*18 + '12345 0 0')
        return proc

    def test_only_current_user_game_clients(self):
        one = self.game(10)
        two = self.game(11)
        (two/'cwd/options.txt').unlink()
        self.assertEqual(one,choose(game_processes(self.root, one.stat().st_uid),None))
        self.assertEqual([],list(game_processes(self.root, one.stat().st_uid + 1)))
        (two/'cwd/options.txt').touch()
        with self.assertRaisesRegex(ValueError, '--pid'):
            choose(game_processes(self.root, one.stat().st_uid),None)
        self.assertEqual(two,choose(game_processes(self.root, two.stat().st_uid),11))
        self.assertEqual('12345', identity(one))

    def test_choose_active_render_task_and_ignore_unrelated_descriptors(self):
        proc = self.game(13)
        (proc/'fdinfo/1').write_text('flags: 6')
        (proc/'fdinfo/2').write_text('drm-engine-render: 123 ns')
        s = Sensors(io.StringIO())
        s.use_process(proc)
        self.assertEqual(proc/'task/2',s.task)
        self.assertEqual([proc/'fdinfo/2'],s.gpu_fds)

    def test_changed_pid_or_thread_stops_incomplete_observation(self):
        proc = self.game(14)
        with patch('observar.identity',side_effect=['1','2','1','3']):
            with self.assertRaisesRegex(ValueError, 'incompleta'):
                collect(proc,5)

    def test_export_is_relative_has_no_paths_or_pids_and_preserves_existing_files(self):
        samples = [dict(monotonic_ns=100_000_000_000+i*10**9, render_runnable_ns=i*50_000_000,
                        cpu_busy_ticks=70+i*250, process_ticks=i*150, clock_ticks=100, local_time='privado',
                        pid=1234) for i in range(3)]
        data = intervals(samples)
        self.assertEqual(1,data[1]['start_s'])
        self.assertEqual(5,data[1]['runnable_pct'])
        self.assertEqual(1,data[0]['other_cpu_cores'])
        self.assertIn('sin dato', summary(samples,data))
        dest = self.root/'reporte.csv'
        save(dest,data)
        before = dest.read_text()
        for text in ('privado','pid','1234','monotonic_ns','local_time'):
            self.assertNotIn(text,before)
        with self.assertRaises(FileExistsError):
            save(dest,data)
        self.assertEqual(before,dest.read_text())

    def test_i915_optional_and_interval_boundary(self):
        lines = [dict(MESSAGE='[drm] Initialized i915 1.6.0', __MONOTONIC_TIMESTAMP='8'),
                 dict(MESSAGE='i915 foo [drm] *ERROR* Atomic update failure on pipe A', __MONOTONIC_TIMESTAMP='100'),
                 dict(MESSAGE='i915 foo GPU HANG', __MONOTONIC_TIMESTAMP='200'),
                 dict(MESSAGE='i915 foo Resetting rcs0', __MONOTONIC_TIMESTAMP='299'),
                 dict(MESSAGE='i915 foo GPU reset', __MONOTONIC_TIMESTAMP='300'),
                 dict(MESSAGE='Unrelated foo GPU HANG', __MONOTONIC_TIMESTAMP='245')]
        with patch('observar.subprocess.run') as invoke:
            invoke.return_value.stdout = '\n'.join(json.dumps(r) for r in reversed(lines)).encode()
            events = i915_events()
            cmd = invoke.call_args.args[0]
            self.assertIn('_TRANSPORT=kernel',cmd)
            self.assertIn('--boot=0',cmd)
            self.assertNotIn('sudo',cmd)
        rows = [dict(monotonic_ns=ns) for ns in (100000,200000,300000)]
        self.assertNotIn('i915_display',intervals(rows)[0])
        data = intervals(rows,events)
        self.assertEqual([1,0],[r['i915_display'] for r in data])
        self.assertEqual([0,2],[r['i915_recovery'] for r in data])
        self.assertNotIn('foo',str(data))
        self.assertIn('pantalla 1',summary(rows,data))

    def test_i915_requires_visible_initialization_and_valid_output(self):
        with patch('observar.subprocess.run') as invoke:
            for output in (b'', b'not JSON', b'{}', b'{"MESSAGE":"i915 hangcheck","__MONOTONIC_TIMESTAMP":"10"}'):
                invoke.return_value.stdout = output
                self.assertIsNone(i915_events())
            invoke.return_value.stdout = b'{"MESSAGE":"[drm] Initialized i915"}'
            self.assertEqual([],i915_events())
        for error in (OSError(), subprocess.TimeoutExpired('journalctl',5),subprocess.CalledProcessError(1,'journalctl')):
            with patch('observar.subprocess.run',side_effect=error):
                self.assertIsNone(i915_events())

    def test_missing_game_and_invalid_sample_window(self):
        with self.assertRaises(ValueError):
            choose([],None)
        with self.assertRaises(ValueError):
            intervals([])
        with self.assertRaises(ValueError):
            intervals([dict(monotonic_ns=10),dict(monotonic_ns=10)])


if __name__ == '__main__':
    unittest.main()
