import unittest

from anv_bench import ROOT, audit_results, verify_gc, verify_modules


VERSION = '0.5.2-alpha.14+linux-anv'
HEADER = '- sodium_intel ' + VERSION + '\n'


def proof(switches, scene='bare', cap=260, vsync=False, config=''):
    return '^' + verify_modules(['AUTO'], VERSION, {'ANV_ASYNC_CULLING': False, **switches},
                                config, scene, cap, vsync, False)


class ActivationTests(unittest.TestCase):
    def test_g1_code_settings_must_be_confirmed_by_the_client(self):
        log = ('[23ns] Using G1\n[24ns] Heap Initial Capacity: 1536M\n[25ns] Heap Max Capacity: 4G\n'
               '-XX:MaxGCPauseMillis=12 -XX:ReservedCodeCacheSize=536870912 -XX:+UseG1GC')
        verify_gc('g1-code', log)
        verify_gc('g1-code-ci2', log + ' -XX:CICompilerCount=2')
        with self.assertRaises(ValueError):
            verify_gc('g1-code-ci2', log)
        for value in ('Using G1', '1536M', '4G', 'Millis=12', '536870912', '+UseG1GC'):
            with self.assertRaises(ValueError):
                verify_gc('g1-code', log.replace(value, '-'))

    def test_alpha22_cloud_opt_out_and_older_jars(self):
        def pattern(n, config):
            return verify_modules(['AUTO'], f'0.5.2-alpha.{n}+linux-anv', {}, config, 'low', 260, False, False)
        self.assertIn('ANV Low reflected clouds applied', pattern(22, ''))
        self.assertNotIn('ANV Low reflected clouds applied', pattern(22, 'override.ANV_TERRAIN=false'))
        self.assertNotIn('ANV Low reflected clouds applied', pattern(21, ''))
        self.assertIn('ANV Low TAA applied', pattern(22, ''))

    def test_independent_clouds_require_both_stages_even_without_terrain_and_ao(self):
        def rule(enabled):
            return verify_modules(['ANV_CLOUDS'], '0.5.2-alpha.22+linux-anv',
                                  {'ANV_CLOUDS': enabled, 'ANV_TERRAIN': False, 'ANV_DBAO': False},
                                  '', 'low', 260, False, False, clouds_switch=True)
        header = '- sodium_intel 0.5.2-alpha.22+linux-anv\n'
        sky = 'SODIUMINTEL_ANV_CLOUDS stage=sky status=applied reason=matched\n'
        water = sky.replace('sky', 'water')
        self.assertRegex(header + sky + water, rule(True))
        self.assertRegex(header + sky.replace('applied', 'skipped'), rule(False))
        for stage in (sky, water):
            self.assertNotRegex(header + stage, rule(True))
            self.assertNotRegex(header + stage, rule(False))

    def test_alpha22_check_both_paths_in_audit(self):
        marker = 'SODIUMINTEL_CPU_AUDIT mismatches=0 pass_key_checks=10 texture_checks=11'
        self.assertEqual(10, audit_results(marker, require_draws=True)['pass_key_checks'])
        for invalid in (marker.replace('=10','=0'), marker.replace('=11','=0'), marker.replace('=0','=1')):
            with self.assertRaises(ValueError):
                audit_results(invalid, require_draws=True)

    def test_alpha21_requires_only_enabled_mip_programs(self):
        def pattern(config):
            return verify_modules(['AUTO'], '0.5.2-alpha.21+linux-anv', {}, config, 'low', 260, False, False)
        for stage in ('even', 'area'):
            self.assertIn('ANV color mip applied ' + r'\(' + stage, pattern(''))
        self.assertNotIn('ANV color mip applied', pattern('override.ANV_BLOOM=false'))
        self.assertIn('Ambient biome coordinates active', pattern(''))
        self.assertNotIn('Ambient biome coordinates active', pattern('override.AMBIENT_PLAN=false'))

    def test_alpha21_sweep_audit_rejects_missing_or_failed_comparisons(self):
        log = 'SODIUMINTEL_CPU_AUDIT mismatches=0'
        self.assertEqual(9, audit_results(log + ' sweep_checks=9', True)['sweep_checks'])
        for invalid in (log, log + ' sweep_checks=0', log.replace('=0', '=1') + ' sweep_checks=9'):
            with self.assertRaises(ValueError):
                audit_results(invalid, True)

    def test_alpha20_checks_active_biome_path(self):
        def pattern(config):
            return verify_modules(['AUTO'], '0.5.2-alpha.20+linux-anv', {}, config, 'low', 260, False, False)
        self.assertIn('Ambient biome coordinates active', pattern(''))
        self.assertNotIn('Ambient biome coordinates active', pattern('override.AMBIENT_PLAN=false'))

    def test_alpha19_requires_temporal_only_with_bloom(self):
        def pattern(config):
            return verify_modules(['AUTO'], '0.5.2-alpha.19+linux-anv', {}, config, 'low', 260, False, False)
        self.assertIn('ANV Low TAA applied', pattern(''))
        self.assertNotIn('ANV Low TAA applied', pattern('override.ANV_BLOOM=false'))

    def test_alpha18_verifies_all_low_terrain_stages(self):
        def pattern(config):
            return verify_modules(['AUTO'], '0.5.2-alpha.18+linux-anv', {}, config, 'low', 260, False, False)
        for stage in ('vertex', 'solid', 'cutout'):
            self.assertIn('ANV Low terrain applied ' + r'\(' + stage, pattern(''))
        self.assertNotIn('ANV Low terrain applied', pattern('override.ANV_TERRAIN=false'))

    def test_fluid_preset_only_adds_temporal_aa_to_the_fast_profile(self):
        def preset(filename):
            lines = (ROOT/filename).read_text().splitlines()
            pairs = dict(line.split('=',1) for line in lines)
            self.assertEqual(len(lines),len(pairs))
            return pairs
        classic, fluid = preset('anv-preset.txt'), preset('anv-fluid.txt')
        self.assertEqual(dict(classic,AA_TYPE='2',SELECTIVE_TAA_V2='false'),fluid)
        self.assertEqual('true',fluid['SHADOW_CASTING'])
        self.assertRegex(HEADER + 'ANV input pacing active', proof({},scene='fluid'))

    def test_lightcpu_reference_and_mesa_allocation_permissions(self):
        legacy = verify_modules(['REF'], '0.5.1-alpha.1', {}, '', 'low', 260, False, False)
        self.assertRegex('- sodium_intel 0.5.1-alpha.1\n', legacy)
        self.assertNotRegex(HEADER, legacy)
        version = '0.5.2-alpha.16+linux-anv'
        pattern = '^' + verify_modules(['AUTO'], version, {'ANV_ASYNC_CULLING': False, 'ANV_SODIUM_TERRAIN': False},
                                      'override.IRIS_VIEWS=false', 'bare', 60, False, False)
        log = ('- sodium_intel ' + version + '\n'
               'allowed=[AMBIENT_PLAN, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN]')
        self.assertRegex(log, pattern)
        self.assertNotRegex(log.replace('AMBIENT_PLAN', 'IRIS_VIEWS'), pattern)

    def test_absent_or_different_jar_fails(self):
        pattern = proof({'ANV_SODIUM_TERRAIN': False})
        self.assertNotRegex('- sodium_intel_test enabled\n', pattern)
        self.assertNotRegex('- sodium_intel 0.5.2-alpha.13+linux-anv\n', pattern)
        self.assertRegex(HEADER, pattern)

    def test_pacing_exclusions(self):
        flags = {'ANV_INPUT_PACING': True, 'ANV_SUN_RAYS': False, 'ANV_TERRAIN': False, 'ANV_SODIUM_TERRAIN': False}
        active = HEADER + 'ANV input pacing active, budget=17420000 ns'
        self.assertRegex(HEADER, proof(flags))
        self.assertNotRegex(HEADER, proof(flags, 'low'))
        self.assertRegex(active, proof(flags, 'low'))
        self.assertNotRegex(active, proof(flags, 'low', cap=60))
        self.assertNotRegex(active, proof(flags, 'low', vsync=True))

    def test_eco_is_optional_and_blocked_by_manual_limits(self):
        flags = {'ANV_SODIUM_TERRAIN': False, 'ANV_GPU_ECO': True}
        active = HEADER + 'ANV GPU eco active'
        self.assertNotRegex(HEADER, proof(flags))
        self.assertRegex(active, proof(flags))
        for options in (dict(cap=60), dict(vsync=True)):
            self.assertRegex(HEADER, proof(flags, **options))
            self.assertNotRegex(active, proof(flags, **options))

    def test_patrix_proof_requires_the_pack_and_candidate(self):
        def patrix(version, enabled=True, **kwargs):
            return '^' + verify_modules(['AUTO'], version, {'ANV_SODIUM_TERRAIN': False,
                    'ANV_ASYNC_CULLING': False, **kwargs}, '', 'bare', 260, False, False, patrix=enabled)
        version = VERSION.replace('.14+', '.15+')
        header = HEADER.replace(VERSION, version)
        active = header + 'Patrix CTM indexed 1252 of 1252 rules for 1033 sprites'
        self.assertRegex(HEADER, patrix(VERSION))
        self.assertNotRegex(header, patrix(version))
        self.assertRegex(active, patrix(version))
        self.assertNotRegex(active, patrix(version, False))
        self.assertNotRegex(active, patrix(version, ANV_PATRIX_CTM=False))

    def test_disabling_medium_rays_also_blocks_the_legacy_path(self):
        flags = {'MAKEUP_LIGHT_WIND': True, 'ANV_INPUT_PACING': False, 'ANV_SUN_RAYS': False}
        rule = proof(flags, scene='medium')
        self.assertRegex(HEADER, rule)
        self.assertNotRegex(HEADER + 'MakeUp 9.6b LightWind SUN_RAYS applied', rule)
        self.assertNotRegex(HEADER + 'ANV MakeUp sun rays applied', rule)

    def test_async_culling_needs_both_paths_and_respects_opt_out(self):
        flags = {'ANV_SODIUM_TERRAIN': False, 'ANV_ASYNC_CULLING': True}
        partial = HEADER + 'ANV async visibility created\n'
        both = partial + 'ANV compact portal created'
        self.assertNotRegex(partial, proof(flags))
        self.assertRegex(both, proof(flags))
        flags['ANV_ASYNC_CULLING'] = False
        self.assertNotRegex(both, proof(flags))
        self.assertNotRegex(HEADER + 'ANV compact portal created', proof(flags))
        self.assertRegex(HEADER, proof(flags))

    def test_long_range_allows_native_hierarchy_even_with_manual_fallback(self):
        def required(distance):
            return '^' + verify_modules(['AUTO'], VERSION, {'ANV_SODIUM_TERRAIN': False},
                                        'override.COMPACT_FOREST=true', 'bare', 260, False, False, distance)
        both = HEADER + 'ANV compact portal created\nANV async visibility created\n'
        self.assertNotRegex(both, required(18))
        self.assertRegex(both + 'ANV compact forest created', required(18))
        self.assertRegex(HEADER, required(19))
        self.assertRegex(HEADER, required(24))

    def test_audit_requires_full_hierarchy_comparisons_when_reused(self):
        marker = 'ANV native traversal reused\n'
        audit = 'SODIUMINTEL_CPU_AUDIT mismatches=0 presence_checks=100 hierarchy_checks=9'
        self.assertEqual(9, audit_results(marker+audit)['hierarchy_checks'])
        for invalid in (marker, marker+audit.replace('=9','=0'),
                        audit.replace('mismatches=0','mismatches=1')+'\n'+audit):
            with self.assertRaises(ValueError):
                audit_results(invalid)

    def test_renderer_requires_both_resource_matches(self):
        pattern = proof({'ANV_SODIUM_TERRAIN': True})
        verified = 'ANV Sodium resource verified sodium:shaders/'
        source = HEADER + 'ANV Sodium terrain applied\n' + verified + 'blocks/block_layer_opaque.fsh\n'
        self.assertNotRegex(source, pattern)
        self.assertRegex(source + verified + 'include/fog.glsl\n', pattern)

    def test_last_explicit_setting_wins(self):
        config = 'override.ANV_SODIUM_TERRAIN=true\noverride.ANV_SODIUM_TERRAIN=false\n'
        self.assertRegex(HEADER, proof({}, config=config))
        self.assertNotRegex(HEADER, proof({'ANV_SODIUM_TERRAIN': True}, config=config))


if __name__ == '__main__':
    unittest.main()
