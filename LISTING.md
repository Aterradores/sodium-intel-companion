# Sodium Intel Companion

## Summary

Experimental Fabric client mod for Sodium on Intel graphics. Targets CPU overhead and Vulkan terrain uploads, with optional Iris shader optimizations.

## Project description

Sodium Intel Companion is a client-side Fabric mod for Minecraft Java Edition 26.3. It focuses on Intel graphics running Vulkan on Windows. It works alongside Sodium and can also optimize parts of Iris's shader setup.

- **Terrain and memory.** Start terrain workers with smaller buffers, reuse idle upload space during renderer reloads and defer buffer cleanup. Large meshes can still grow their buffers.
- **CPU work.** Reduce repeated calculations in chunk lookups and ambient particle sampling. On Sodium 0.9.4, use compact storage for supported fallback visibility queries.
- **Optional shaders.** Reduce temporary Java objects during Iris rendering. Apply lighting, shadow and wind optimizations only to recognized shader programs. Other presets may produce different programs and bypass those changes.
- **Diagnostics.** Check the active renderer with `/sodiumintel status`. Run `/sodiumintel capture start 60` in a world to record frame times and check for spikes.

Back up your world and use a separate test profile. Install Java 25, Fabric Loader 0.20.1 or later, Fabric API and Sodium 0.9.4 for Minecraft 26.3. Place the Companion JAR in `mods`, select Vulkan and restart. For the tested shader setup, add Iris 1.12.3 and select MakeUp Ultra Fast 9.6b on Medium.

**Alpha limitations.** Tests on a single Intel UHD 620 showed lower average Java allocation rates than our previous build. The fixed scene had more frames over 50 ms. Stutter remains possible. We have no measurements of energy savings or performance gains over stock Sodium. See the [full results](https://github.com/Aterradores/sodium-intel-companion/blob/main/BENCHMARKS.md).

We plan to investigate slow frames during chunk loading and test more Intel hardware. [Report an issue](https://github.com/Aterradores/sodium-intel-companion/issues) with your GPU, driver, Java and mod versions, shader settings and steps to reproduce it.

Independent MIT-licensed project by Emilio. No official affiliation with Intel, Mojang, Microsoft, Fabric, Sodium or Iris.

## Version changelog

## LightCPU 1 for Minecraft 26.3

**Experimental Alpha.** Install the main JAR in a separate Fabric client profile with Java 25, Fabric Loader 0.20.1 or later, Fabric API and Sodium 0.9.4+mc26.3. Sodium 0.9.3+mc26.3 skips compact visibility. Iris is optional. We tested Iris 1.12.3 and MakeUp Ultra Fast 9.6b on Medium.

### Changes since LightWind 1

- Reduce repeated arithmetic in client chunk lookups and specialize common ambient particle queries.
- Store fallback visibility in compact columns on supported Sodium configurations. Rebuild Sodium's original tree when required.
- Scan GLSL qualifiers directly and reduce temporary objects when Iris prepares attachments, sampler views, phase names and texel maps.
- Retain LightWind's fingerprint-checked lighting, shadow and foliage changes, Vulkan terrain transfers and deferred buffer cleanup.

### What we observed

On one Windows PC with Intel UHD 620 graphics, pooled CPU time per frame fell from 11.94 to 11.31 ms under a stationary camera and from 94.44 to 90.48 ms in flight. One run in each pair got worse. Frames over 50 ms **rose from 18 to 28** under the canopy and fell from 183 to 167 in flight. The worst flight frame still took 163.21 ms.

The baseline was LightWind 1. These results cannot predict gains over stock Sodium, battery life or input latency. The two visual checks showed small pixel differences. All 92 Java tests passed with local fixtures. Without those fixtures, 82 passed and 10 were skipped.

[Installation and troubleshooting](https://github.com/Aterradores/sodium-intel-companion/blob/main/README.md) · [Test methods, known issue and limitations](https://github.com/Aterradores/sodium-intel-companion/blob/main/BENCHMARKS.md) · [Report a regression](https://github.com/Aterradores/sodium-intel-companion/issues)

Work will continue on chunk-loading spikes, Vulkan waits and compatibility across Intel drivers. Please include your settings and a repeatable test case when reporting a problem.
