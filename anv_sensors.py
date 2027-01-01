"""Read-only samples from the test process and Linux. Missing counters stay blank."""
from pathlib import Path
import csv
import os
import re
import time


def read(path):
    try:
        return path.read_text().strip()
    except (OSError, AttributeError):
        return ''


def first(files):
    return next((f for f in files if f.is_file()), None)


class Sensors:
    def __init__(self, out, log=None):
        self.writer = csv.writer(out)
        self.writer.writerow(('local_time', 'package_mC', 'gpu_MHz', 'monotonic_ns', 'cpu_busy_ticks',
                              'cpu_total_ticks', 'process_ticks', 'render_cpu_ns', 'render_runnable_ns',
                              'render_timeslices', 'drm_render_ns', 'cpu_pressure_us', 'clock_ticks',
                              'package_throttle_count', 'package_throttle_ms'))
        self.log = log
        self.pos = 0
        self.task = self.proc = None
        self.clocks = os.sysconf('SC_CLK_TCK') if hasattr(os, 'sysconf') else ''
        self.gpu_fds = []
        self.thermal = Path('/sys/devices/system/cpu/cpu0/thermal_throttle')
        self.temp = first(t.parent/'temp' for t in Path('/sys/class/thermal').glob('thermal_zone*/type')
                          if read(t) == 'x86_pkg_temp')
        self.freq = first(d.parent/'gt_act_freq_mhz' for d in Path('/sys/class/drm').glob('card[0-9]*/device')
                          if read(d/'vendor') == '0x8086')

    def use_process(self, proc):
        # Driver helpers can inherit the render thread's name. Select the
        # longest-running matching task by actual CPU time, not by TID.
        tasks = [path.parent for path in (proc/'task').glob('*/comm') if read(path) == 'Render thread']
        self.task = max(tasks, key=lambda t: int((read(t/'schedstat') or '0').split()[0]), default=None)
        self.gpu_fds = [f for f in (proc/'fdinfo').glob('*') if 'drm-engine-render:' in read(f)]
        self.proc = proc

    def attach(self):
        if self.log is None:
            return
        try:
            with self.log.open('rb') as stream:
                stream.seek(self.pos)
                data = stream.read()
                self.pos += max(0, len(data) - 512)
            pid = re.search(rb'\(ANV\) Test device=.*? pid=(\d+)\r?\n', data)
            if not pid:
                return
            self.use_process(Path('/proc')/pid[1].decode())
        except OSError:
            pass

    def sample(self):
        if self.proc is None:
            self.attach()
        now = time.monotonic_ns()
        ticks = read(Path('/proc/stat')).partition('\n')[0].split()[1:9]
        total = busy = process = ''
        sched = ['', '', '']
        clients = {}
        pressure = re.search(r'^some .* total=(\d+)', read(Path('/proc/pressure/cpu')))
        if len(ticks) == 8:
            total = sum(map(int, ticks))
            busy = total - int(ticks[3]) - int(ticks[4])
        if self.proc is not None:
            cpu = read(self.proc/'stat').rpartition(') ')[2].split()
            if len(cpu) >= 13:
                process = int(cpu[11]) + int(cpu[12])
            if self.task:
                s = read(self.task/'schedstat').split()
                if len(s) == 3:
                    sched = s
            for f in self.gpu_fds:
                info = read(f)
                key = re.search(r'drm-client-id:\s+(\d+)', info)
                ns = re.search(r'drm-engine-render:\s+(\d+) ns', info)
                if key and ns:
                    clients[key[1]] = int(ns[1])
        self.writer.writerow((time.strftime('%H:%M:%S'), read(self.temp), read(self.freq), now, busy, total,
                              process, *sched, sum(clients.values()) if clients else '',
                              pressure[1] if pressure else '', self.clocks, read(self.thermal/'package_throttle_count'),
                              read(self.thermal/'package_throttle_total_time_ms')))
