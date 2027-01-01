"""Isolated client runs. Example: python anv_bench.py ../lab A1:A B1:AUTO --scene low
Use A for no mod, C for common hooks, AUTO for defaults, REF for a reference JAR,
or a comma-separated list of features. Prefix with ? for a probe or + to profile.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
import zipfile

from anv_sensors import Sensors
from anv_report import frame_metrics, measurements

ROOT = Path(__file__).resolve().parent
PACK_SHA = 'c5c864c7865e5161e6dcd806f18b430fe94be5c9611a3f96644eb475f1454206'
LEGACY = ('COMPOSITE_ELISION', 'ANV_TERRAIN')
DEFAULTS = LEGACY + ('ANV_INPUT_PACING', 'ANV_SODIUM_TERRAIN', 'ANV_SUN_RAYS', 'ANV_ASYNC_CULLING')
ALLOCATION_PLANS = ('AMBIENT_PLAN', 'IRIS_VIEWS', 'EXTENDED_SHADER', 'DRAW_UNIFORMS', 'BINDING_PLAN')
PROOF = {
    **{key: rf'allowed=\[[^\]]*\b{key}\b' for key in ALLOCATION_PLANS},
    'ANV_TERRAIN': 'ANV terrain applied .*cutout=true, early fog, PCF4',
    'COMPOSITE_ELISION': 'Elided proven identity composite pass pair',
    'MAKEUP_LIGHT_WIND': 'ANV MakeUp LightWind applied',
    'WIND_PAUSE': 'ANV WindPause STATIC bound',
    'SHADOW_PASS': 'ANV MakeUp shadow depth-only applied',
    'CUTOUT_PREPASS': 'ANV CUTOUT EQUAL bound',
    'FACE_CULLING_CACHE': 'ANV face key checked',
    'COMPACT_FOREST': 'ANV compact forest created',
    'MESH_MEMORY': 'meshMemory=true',
    'ANV_INPUT_PACING': 'ANV input pacing active',
    'ANV_SODIUM_TERRAIN': 'ANV Sodium terrain applied',
    'ANV_DBAO': 'ANV Low ambient applied',
    'ANV_CLOUDS': 'SODIUMINTEL_ANV_CLOUDS stage=sky status=applied',
    'ANV_BLOOM': 'ANV Low bloom applied',
    'ANV_SUN_RAYS': 'ANV MakeUp sun rays applied',
    'ANV_ASYNC_CULLING': 'ANV async visibility created',
    'ANV_GPU_ECO': 'ANV GPU eco active',
    'ANV_PATRIX_CTM': 'Patrix CTM indexed [1-9]',
}

PATRIX_FILES = {
    'Patrix_26.3_32x_basic.zip': 'da9e9e17ec3a2808dd1440d45d37f85a65191a3d921a47bcb15050fd501df9bc',
    'continuity-3.0.1+26.3.jar': '429fb0946118e86cce8ace8b57d07e1971088fb3f8115439bb0f2f12df14f511',
    'entity_model_features-3.3.17-26.3-fabric.jar': 'd4e78270aedaf20fe8756f43533f6c768f08de4b41b9be8d5855a75a3c191bbd',
    'entity_texture_features-7.2.11-26.3-fabric.jar': 'ed840e36d6135f2d62dfbe19c3c68bd02287aef6805d19ed370bfd7636e54233',
}


def stats(dest):
    rows = measurements(dest/'timing.csv')
    result = frame_metrics(rows)
    if sum(int(r['poll_to_present_ns']) >= 0 for r in rows) < 0.99 * len(rows):
        raise ValueError('Insufficient matched event and present calls')
    print(dest.name, len(rows), '%.2f FPS' % result['fps'],
          'p50/98/99.5 ms', *('%.3f' % result[key] for key in ('p50_ms', 'p98_ms', 'p995_ms')),
          'poll-present p50 %.3f ms' % result['poll_present_ms'], flush=True)


def scene_args(lab, dest, scene):
    if scene == 'sodium':
        return []
    if scene == 'bare':
        return ['-Pwith_iris']
    original = lab/'MakeUp-UltraFast-9.6b.zip'
    if hashlib.sha256(original.read_bytes()).hexdigest() != PACK_SHA:
        raise ValueError('Wrong shader pack')
    options = (ROOT/'anv-preset.txt').read_text()
    preset = scene
    if scene == 'custom':
        preset = 'Custom'
        if Path(str(original)+'.txt').read_text() != options:
            raise ValueError('Expected anv-preset.txt next to the pack as MakeUp-UltraFast-9.6b.zip.txt')
    elif scene in ('balanced', 'fluid'):
        preset = 'Custom'
        options = (ROOT/f'anv-{scene}.txt').read_text()
    elif scene == 'low':
        options = (ROOT/'anv-low.txt').read_text()
    elif scene == 'shadowless_low':
        options = options.replace('SHADOW_CASTING=true', 'SHADOW_CASTING=false')
    elif scene == 'medium':
        options = ''
    pack = dest/'test.zip'
    shutil.copyfile(original, pack)
    (dest/'preset.txt').write_text(options)
    (dest/'test.zip.txt').write_text(options)
    return ['-Pwith_iris', f'-Ptest_shader={pack}', f'-Panv_preset={preset}']


def version_for(artifact):
    if artifact:
        with zipfile.ZipFile(artifact) as jar:
            mod = json.loads(jar.read('fabric.mod.json'))
            if mod['id'] != 'sodium_intel':
                raise ValueError('Expected a Sodium Intel Companion release JAR')
            return mod['version']
    return re.search(r'^mod_version=(.*)$', (ROOT/'gradle.properties').read_text(), re.M)[1]


def independent_clouds(artifact):
    # Both Alpha.22 builds have the same version. Inspect the feature enum of the actual JAR.
    if not artifact:
        return True
    with zipfile.ZipFile(artifact) as jar:
        enum = 'dev/sodiumintel/DriverPlan$Feature.class'
        return enum in jar.namelist() and b'ANV_CLOUDS' in jar.read(enum)


def verify_modules(modules, version, switches, config, scene, cap, vsync, profile, distance=6, patrix=False,
                   clouds_switch=False):
    if modules == ['A']:
        return r'(?![\s\S]*- sodium_intel )'
    old = 'alpha.13' in version
    release = re.match(r'0\.5\.2-alpha\.(\d+)\+', version)
    alpha = int(release[1]) if release else 0
    expected = set()
    forbidden = set()
    if 'AUTO' in modules or 'REF' in modules:
        expected.update(LEGACY if old else DEFAULTS)
        if 16 <= alpha <= 22:
            expected.update(ALLOCATION_PLANS)
        if 17 <= alpha <= 22 and scene == 'low':
            expected.update(('ANV_BLOOM', 'ANV_DBAO'))
            if clouds_switch:
                expected.add('ANV_CLOUDS')
        if patrix and not old and 'alpha.14' not in version:
            expected.add('ANV_PATRIX_CTM')
        for key, value in re.findall(r'^override\.(\w+)\s*=\s*(true|false)\s*$', config, re.M):
            if key not in PROOF:
                continue
            if value == 'true':
                expected.add(key)
                forbidden.discard(key)
            else:
                expected.discard(key)
                forbidden.add(key)
    for key, value in switches.items():
        if value:
            expected.add(key)
            forbidden.discard(key)
        else:
            expected.discard(key)
            forbidden.add(key)
    if scene != 'custom':
        expected.difference_update({'MAKEUP_LIGHT_WIND', 'WIND_PAUSE', 'SHADOW_PASS', 'CUTOUT_PREPASS'})
        if scene != 'shadowless_low':
            expected.discard('COMPOSITE_ELISION')
        if old or scene not in ('low', 'balanced'):
            expected.discard('ANV_TERRAIN')
    if scene != 'low':
        expected.discard('ANV_CLOUDS')
    if scene not in ('low', 'medium', 'balanced'):
        expected.discard('ANV_SUN_RAYS')
    if scene not in ('bare', 'sodium'):
        expected.discard('ANV_SODIUM_TERRAIN')
    if not patrix:
        expected.discard('ANV_PATRIX_CTM')
        forbidden.add('ANV_PATRIX_CTM')
    if cap < 260 or vsync:
        expected.discard('ANV_GPU_ECO')
        forbidden.add('ANV_GPU_ECO')
        expected.discard('ANV_INPUT_PACING')
        forbidden.add('ANV_INPUT_PACING')
    elif scene in ('bare', 'sodium'):
        # No guaranteed Vulkan slack on the fast path. A park would be unwarranted.
        expected.discard('ANV_INPUT_PACING')
    proof = r'(?=[\s\S]*- sodium_intel ' + re.escape(version) + r'\s)'
    if 18 <= alpha <= 22 and scene == 'low' and 'ANV_TERRAIN' in expected:
        for stage in ('vertex', 'solid', 'cutout'):
            proof += r'(?=[\s\S]*ANV Low terrain applied \(' + stage + r'\))'
    if 'ANV_CLOUDS' in expected:
        proof += r'(?=[\s\S]*SODIUMINTEL_ANV_CLOUDS stage=water status=applied)'
    if 'ANV_CLOUDS' in forbidden:
        proof += r'(?![\s\S]*SODIUMINTEL_ANV_CLOUDS stage=water status=applied)'
    if not clouds_switch and alpha == 22 and scene == 'low' and 'ANV_TERRAIN' in expected:
        proof += r'(?=[\s\S]*ANV Low reflected clouds applied)'
    if 19 <= alpha <= 22 and scene == 'low' and 'ANV_BLOOM' in expected:
        proof += r'(?=[\s\S]*ANV Low TAA applied)'
        if 21 <= alpha <= 22:
            for stage in ('even', 'area'):
                proof += r'(?=[\s\S]*ANV color mip applied \(' + stage + r'\))'
    if 20 <= alpha <= 22 and 'AMBIENT_PLAN' in expected:
        proof += r'(?=[\s\S]*Ambient biome coordinates active)'
    if version == '0.5.1-alpha.1' and modules == ['REF']:
        # LightCPU predates driver profiles. AnvBench checks its live ANV device.
        return proof
    if distance > 18:
        # The fallback and worker both keep the original Sodium hierarchy
        # outside 288 blocks. A smaller internal request can still qualify.
        expected.difference_update({'ANV_ASYNC_CULLING', 'COMPACT_FOREST'})
    if 'ANV_ASYNC_CULLING' in expected:
        proof += r'(?=[\s\S]*ANV compact portal created)'
    if 'ANV_ASYNC_CULLING' in forbidden:
        proof += r'(?![\s\S]*ANV compact portal created)'
    if 'ANV_SODIUM_TERRAIN' in expected:
        for path in ('include/fog.glsl', 'blocks/block_layer_opaque.fsh'):
            proof += r'(?=[\s\S]*ANV Sodium resource verified sodium:shaders/' + re.escape(path) + ')'
    proof += ''.join(r'(?=[\s\S]*' + PROOF[m] + ')' for m in sorted(expected))
    proof += ''.join(r'(?![\s\S]*' + PROOF[m] + ')' for m in sorted(forbidden))
    if 'ANV_SUN_RAYS' in forbidden and not old:
        proof += r'(?![\s\S]*MakeUp 9\.6b LightWind SUN_RAYS applied)'
    if modules in (['C'], ['C0']) and not profile:
        proof += r'(?=[\s\S]*allowed=\[\])'
    return proof


G1_CODE_CACHE = ('g1-code', 'g1-code-ci2')
G1_DESKTOP = ('g1-12', *G1_CODE_CACHE)


def verify_gc(mode, log):
    name = 'The Z Garbage Collector' if mode == 'zgc' else 'G1'
    if not re.search(r'^\[\d+ns\] Using ' + name + r'$', log, re.M):
        raise ValueError('Test JVM did not confirm ' + name)
    if mode in G1_DESKTOP and ('Heap Initial Capacity: 1536M' not in log or
                                       'Heap Max Capacity: 4G' not in log):
        raise ValueError('Test JVM did not confirm the G1 heap sizes')
    if mode in G1_CODE_CACHE:
        flags = {'-XX:ReservedCodeCacheSize=536870912', '-XX:MaxGCPauseMillis=12', '-XX:+UseG1GC'}
        if mode == 'g1-code-ci2':
            flags.add('-XX:CICompilerCount=2')
        if not any(flags.issubset(line.split()) for line in log.splitlines()):
            raise ValueError('Test JVM did not confirm the G1 code cache, compiler settings and pause target')


def audit_results(log, require_sweeps=False, require_draws=False):
    reports = re.findall(r'SODIUMINTEL_CPU_AUDIT ([^\r\n]+)', log)
    if not reports:
        raise ValueError('Missing visibility audit')
    counts = [dict((k, int(n)) for k,n in re.findall(r'(\w+)=(\d+)', line)) for line in reports]
    if any(r.get('mismatches') != 0 for r in counts):
        raise ValueError('CPU reference mismatch')
    final = counts[-1]
    if 'ANV native traversal reused' in log and not (
            final.get('presence_checks', 0) and final.get('hierarchy_checks', 0)):
        raise ValueError('Missing hierarchy or presence checks')
    if require_sweeps and not final.get('sweep_checks', 0):
        raise ValueError('Missing particle collision checks')
    if require_draws and not (final.get('pass_key_checks', 0) and final.get('texture_checks', 0)):
        raise ValueError('Missing Iris pass key or texture checks')
    return final


def run(args, spec):
    if args.gc in G1_DESKTOP and not args.desktop:
        raise ValueError(args.gc + ' requires --desktop')
    name, mode = spec.split(':')
    if not re.fullmatch(r'[a-zA-Z0-9_-][a-zA-Z0-9._-]*', name):
        raise ValueError('Invalid run label')
    probe, profile = mode.startswith('?'), mode.startswith('+')
    if args.motion and probe:
        raise ValueError('Motion requires a timed run')
    modules = mode.lstrip('?+').split(',')
    control = modules == ['A']
    reference = 'REF' in modules
    inherit = reference or 'AUTO' in modules
    if reference and not args.reference:
        raise ValueError('REF requires --reference')
    if control and (profile or args.audit):
        raise ValueError('Companion diagnostics unavailable with A')
    requested = [m for m in modules if m not in ('AUTO', 'C', 'C0', 'REF', 'A')]
    for feature in requested:
        if feature.removeprefix('-') not in PROOF:
            raise ValueError('Unknown module ' + feature)
    if not control and 'A' in modules:
        raise ValueError('A must be used on its own')
    dest = (args.results or args.lab/'runs').resolve()/name
    dest.mkdir(parents=True)
    game = ROOT/'build'/('.anv-patrix' if args.patrix_dir else '.anv-client')/'vulkan'
    cfg = dest/'config.properties'
    if args.config:
        if not (control or inherit):
            raise ValueError('Use --config with AUTO, REF or A')
        config = args.config.read_text().rstrip() + '\n'
    else:
        pacing = 'false' if modules == ['C0'] else 'true'
        config = f'driverProfile=AUTO\nstagingAwareScheduling={pacing}\nintegratedWorkerHeadroom=false\n'
    switches = {f: False for f in DEFAULTS + ALLOCATION_PLANS + ('COMPACT_FOREST', 'ANV_PATRIX_CTM', 'ANV_BLOOM', 'ANV_DBAO', 'ANV_CLOUDS') if not (inherit or control)}
    switches.update({f.removeprefix('-'): not f.startswith('-') for f in requested})
    cfg.write_text(config + ''.join(f'override.{f}={str(on).lower()}\n' for f, on in switches.items()))
    artifact = None if control else (args.reference if reference else args.candidate)
    version = None if control else version_for(artifact)
    proof = verify_modules(modules, version, switches, config, args.scene, args.cap, args.vsync, profile,
                           args.distance, bool(args.patrix_dir), independent_clouds(artifact))
    if args.fabric_api:
        with zipfile.ZipFile(args.fabric_api) as jar:
            api = json.loads(jar.read('fabric.mod.json'))
        if api['id'] != 'fabric-api':
            raise ValueError('Expected Fabric API')
        proof += r'(?=[\s\S]*- fabric-api ' + re.escape(api['version']) + r'\s)'
    cmd = ['./gradlew', '--offline', '--max-workers=3', 'runClientGameTest',
           f'-Panv_dir={dest}', f'-Panv_proof=^{proof}', f'-Ptest_driver_config={cfg}',
           f'-Panv_seconds={args.seconds}', f'-Panv_warmup={args.warmup}',
           f'-Panv_cap={args.cap}', f'-Panv_distance={args.distance}', *scene_args(args.lab, dest, args.scene)]
    if args.patrix_dir:
        for filename, digest in PATRIX_FILES.items():
            with (args.patrix_dir / filename).open('rb') as f:
                if hashlib.file_digest(f, 'sha256').hexdigest() != digest:
                    raise ValueError('Unexpected Patrix test file ' + filename)
        cmd.append(f'-Panv_patrix={args.patrix_dir.resolve()}')
    if artifact:
        cmd.append(f'-Ptest_addon_jar={artifact.resolve()}')
    if args.fabric_api:
        cmd.append(f'-Ptest_fabric_api={args.fabric_api.resolve()}')
    if args.audit:
        cmd.append('-Paudit_cpu=true')
    if args.gc != 'default':
        cmd.append('-Panv_gc=' + args.gc)
    if args.jfr:
        cmd.append('-Panv_jfr=true')
    if args.updates:
        cmd.append('-Panv_updates=true')
    if args.vsync:
        cmd.append('-Panv_vsync=true')
    if args.dump:
        cmd.append('-Ptest_dump_all')
    if args.desktop:
        cmd.append('-Panv_desktop=true')
    if args.sweep:
        cmd.append('-Panv_sweep=true')
    if args.motion:
        cmd.append('-Panv_motion=true')
    if not args.synchronized:
        cmd.append('-Panv_independent=true')
    if control:
        cmd.append('-Ptest_without_addon')
    if probe:
        cmd.append('-Panv_probe=true')
    if profile:
        cmd.append('-Panv_profile=true')
        if args.passes:
            cmd.append('-Panv_passes=true')
    record = dict(spec=spec, scene=args.scene, isolated_client=True, gc_mode=args.gc, cap=args.cap, warmup=args.warmup, seconds=args.seconds,
                  distance=args.distance, synchronized=args.synchronized, sweep=args.sweep, desktop=args.desktop, vsync=args.vsync, updates=args.updates, version=version, proof=proof,
                  sha256=hashlib.sha256(artifact.read_bytes()).hexdigest() if artifact else None)
    if args.patrix_dir:
        record.update(patrix=PATRIX_FILES)
    if args.motion:
        record.update(motion=True)
    if args.audit:
        record.update(audit_cpu=True)
    if args.updates:
        record.update(expected_batches=args.seconds * 4 - 1)
    if args.jfr:
        record.update(jfr=True)
    if args.desktop:
        record.update(heap_mib=[1536 if args.gc in G1_DESKTOP else 512, 4096])
        if args.gc in ('g1-16', *G1_DESKTOP):
            record['max_gc_pause_millis'] = 16 if args.gc == 'g1-16' else 12
        if args.gc in G1_CODE_CACHE:
            record['reserved_code_cache_mib'] = 512
        if args.gc == 'g1-code-ci2':
            record['compiler_threads'] = 2
    if args.fabric_api:
        record.update(fabric_api=api['version'], fabric_api_sha256=hashlib.sha256(args.fabric_api.read_bytes()).hexdigest())
    (dest/'run.json').write_text(json.dumps(record, indent=2) + '\n')
    print(time.ctime(), args.scene, spec, version, flush=True)
    started = time.time()
    log = dest/'gradle.log'
    try:
        with log.open('w') as out, (dest/'thermal.csv').open('w', newline='') as sensors:
            sampler = Sensors(sensors, log)
            with subprocess.Popen(cmd, cwd=ROOT, stdout=out, stderr=subprocess.STDOUT) as proc:
                while proc.poll() is None:
                    sampler.sample()
                    sensors.flush()
                    try:
                        proc.wait(timeout=1)
                    except subprocess.TimeoutExpired:
                        pass
    finally:
        (dest/'test.zip').unlink(missing_ok=True)
        (dest/'test.zip.txt').unlink(missing_ok=True)
    latest = game/'logs/latest.log'
    if latest.exists() and latest.stat().st_mtime >= started:
        shutil.copy(latest, dest/'latest.log')
    if profile:
        for sub in ['sodium-intel-gpu', 'sodium-intel-captures']:
            for csv_path in (game/sub).glob('*.csv'):
                if csv_path.stat().st_mtime >= started:
                    shutil.copy(csv_path, dest/(sub+'.csv'))
    if proc.returncode:
        raise SystemExit('Failed: '+str(dest))
    if args.audit or (profile and version.startswith('0.5.2-alpha.22+')):
        sweeps = version.startswith(('0.5.2-alpha.21+', '0.5.2-alpha.22+')) and 'Ambient biome coordinates active' in proof
        draws = version.startswith('0.5.2-alpha.22+') and args.scene == 'low' and PROOF['IRIS_VIEWS'] in proof
        counts = audit_results(log.read_text(errors='replace'), require_sweeps=sweeps, require_draws=draws)
        print('Audit:', counts, flush=True)
    if args.gc != 'default':
        verify_gc(args.gc, log.read_text(errors='replace'))
    if args.motion:
        from giros import summary
        if not (dest/'motion.csv').is_file() or not (dest/'queue.csv').is_file():
            raise ValueError('Missing motion or Vulkan measurements')
        summary(dest)
    if not probe:
        stats(dest)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('lab', type=Path)
    parser.add_argument('runs', nargs='+', metavar='NAME:MODULE')
    parser.add_argument('--audit', action='store_true', help='Check visibility against native trees in a separate run')
    parser.add_argument('--gc', choices=('default', 'g1-16', *G1_DESKTOP, 'zgc'), default='default',
                        help='Benchmark JVM only. g1-12 uses G1, Xms1536m, Xmx4096m and MaxGCPauseMillis=12. '
                             'g1-code adds ReservedCodeCacheSize=512m. g1-code-ci2 also sets CICompilerCount=2.')
    parser.add_argument('--jfr', action='store_true', help='Collect sampled CPU and allocations in a separate diagnostic run')
    parser.add_argument('--updates', action='store_true', help='Rebuild eight terrain sections every five server ticks')
    parser.add_argument('--vsync', action='store_true', help='Check the VSync exclusion')
    parser.add_argument('--dump', action='store_true', help='Save local GLSL for development only')
    parser.add_argument('--desktop', action='store_true', help='Use the 1366x768 desktop fixture settings including fancy clouds and UI scale 2')
    camera = parser.add_mutually_exclusive_group()
    camera.add_argument('--motion', action='store_true', help='Test virtual relative mouse motion through the world draw and presentation')
    camera.add_argument('--sweep', action='store_true', help='Move the camera through a repeatable 8-second arc')
    parser.add_argument('--synchronized', action='store_true', help='Keep the original Fabric GameTest tick fence')
    parser.add_argument('--results', type=Path, help='Store measurements separately, e.g. in tmpfs')
    parser.add_argument('--passes', action='store_true', help='Sample individual render passes in + profiles')
    parser.add_argument('--scene', choices=('custom', 'low', 'balanced', 'fluid', 'shadowless_low', 'medium', 'bare', 'sodium'), default='custom')
    parser.add_argument('--reference', type=Path, help='Previous JAR for REF comparisons')
    parser.add_argument('--candidate', type=Path, help='Test a packaged JAR instead of the source tree')
    parser.add_argument('--fabric-api', type=Path, help='Use a local Fabric API distribution at runtime')
    parser.add_argument('--patrix-dir', type=Path, help='Local Patrix 32x Basic 93 and its three verified dependencies')
    parser.add_argument('--config', type=Path, help='Starting Intel properties for AUTO and REF')
    parser.add_argument('--seconds', type=int, choices=range(5, 301), metavar='5..300', default=60)
    parser.add_argument('--warmup', type=int, choices=range(3, 181), metavar='3..180', default=46)
    parser.add_argument('--cap', type=int, choices=range(10, 261), metavar='10..260', default=260)
    parser.add_argument('--distance', type=int, choices=range(2, 25), metavar='2..24', default=5)
    args = parser.parse_args()
    for spec in args.runs:
        run(args, spec)
