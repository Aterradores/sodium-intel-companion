<a href="assets/naturecore.png"><img src="assets/naturecore-icon.png" alt="NatureCore, the Sodium Intel Companion logo" width="128" height="128" align="right"></a>

# Sodium Intel Companion

**LightCPU 1 • 0.5.1-alpha.1 • Minecraft Java Edition 26.3 • Fabric • Client only**

Sodium Intel Companion is an experimental rendering mod for players who use Sodium on Intel graphics. It targets CPU work, short-lived Java objects and Vulkan terrain transfers on Windows. If you use Iris, it also changes how the client prepares shader passes. A separate set of lighting and foliage changes applies to specific MakeUp Ultra Fast shaders.

[Download the Alpha](https://github.com/Aterradores/sodium-intel-companion/releases/tag/v0.5.1-alpha.1) · [Read the test report](BENCHMARKS.md) · [Report a problem](https://github.com/Aterradores/sodium-intel-companion/issues)

**Should you try it?** If you can test in a separate profile and report frame times, yes. On one UHD 620, the fixed scene used less CPU time per frame on average but had more frames over 50 ms. Flight results were more encouraging. Both comparisons used our previous LightWind 1 build as the baseline. We haven't established a speedup over stock Sodium or measured power savings.

## Installation

1. Back up your world and create a separate Minecraft **26.3** profile. Use Java 25 and [Fabric Loader](https://fabricmc.net/use/installer/) 0.20.1 or later.
2. Install [Fabric API](https://modrinth.com/mod/fabric-api) and [Sodium](https://modrinth.com/mod/sodium). We tested Fabric API 0.168.0+26.3 and Sodium 0.9.4+mc26.3. The manifest also accepts Sodium 0.9.3+mc26.3, which skips the compact visibility path.
3. For shaders, add [Iris](https://modrinth.com/mod/iris) 1.12.3+mc26.3. To match our tests, put [MakeUp Ultra Fast](https://modrinth.com/shader/makeup-ultra-fast-shaders) 9.6b in `shaderpacks` and select the Medium preset.
4. Remove older copies of this mod. Put **sodium-intel-companion-0.5.1-alpha.1.jar** in the profile's `mods` folder. Leave the sources JAR and GitHub source archives out.
5. Select Vulkan, restart the game, join a world and run `/sodiumintel status`. Check the GPU, renderer, driver, memory mapping and transfer settings. This command does not confirm that an individual shader matched.

To roll back, close Minecraft and remove the Companion JAR. Keep the rest of the profile unchanged for a fair comparison.

## What's new in LightCPU 1

| Area | What the code does | Where it falls back or preserves behavior |
|---|---|---|
| Client chunk lookup | Precomputes a reciprocal for the circular chunk store to avoid two remainder operations per lookup. | Distance checks, coordinate checks and atomic reads stay in place. Unsupported or changed diameters use the original calculation. |
| Ambient particles | Specializes the common single positional layer and samples at the block center. | Biome modifiers and validation still run. Custom, time-dependent and multilayer queries use the standard path. No biome results are cached. |
| Sodium visibility | Packs each horizontal column into 64 bits in independent fallback visibility snapshots. | Requires Sodium 0.9.4's exact collector, dual-tree support and a build distance of 0–288 blocks. Ordered traversal, patches, unusual inserts, overflow or late writes rebuild the original tree. Terrain draw ordering stays with Sodium. |
| GLSL loading | Scans qualifier lists directly during shader loading with Iris 1.12.3 and glsl-transformer 3.0.0-pre3. | Preserves first-match order and node identity. The scan retains no syntax trees. |
| Color attachments | Builds an immutable list after Iris checks that the framebuffer is open. | Resolves each target on every call, including duplicates. Order, nulls and errors are preserved. |
| Samplers, phase names and texel views | Keeps sampler views tied to the live map, reuses names within a pipeline and starts each pass with a small, growable texel map. | The optimization does not carry GPU handles from one pass to the next. |

These changes target CPU work and allocation. A shorter Java call path alone doesn't tell us how many GPU draw calls ran or how long a frame took.

## What carries over from LightWind 1

### Iris, lighting and leaf motion

The [shader policy](src/main/java/dev/sodiumintel/MakeUpShaderPolicy.java) and [LightWind transforms](src/main/java/dev/sodiumintel/MakeUpLightWind.java) check shader source fingerprints. A different pack, preset or Iris build can change the generated source and leave these optimizations inactive. The mod doesn't edit your shader pack on disk.

- **Foliage.** Recognized leaf vertices take a direct wind-weight path. Other plants keep their UV checks and grass exceptions. The transform preserves Iris's matrix multiplication and reverse-Z projection.
- **Local light.** The terrain path avoids redundant handheld light work outside the light radius and keeps the final clamp.
- **Shadows.** Matching programs disable shadow mipmaps, so the transform can explicitly sample level zero. It keeps the four shadow taps and comparison samplers where needed. Gloss can still contribute when direct light is zero, so both terms matter before skipping work.
- **Cutout terrain.** Fog sampling moves ahead of fragment discard to keep neighboring fragments available for implicit derivatives. This is particularly relevant around leaf edges.

The visual comparison checks whether LightCPU preserved LightWind's output. It cannot establish whether LightWind reproduced an unmodified shader pack exactly.

### Terrain and Vulkan

The Intel options in Sodium persist in `config/sodium-intel.properties`. Some general client optimizations run independently of these switches.

| Option | Default | Behavior |
|---|---|---|
| Optimize Vulkan terrain (`stagingAwareScheduling`) | On | Reduces initial terrain scratch space per worker, checks for newly available upload space and reuses an idle staging buffer during renderer reloads. Large meshes can still grow their buffers. |
| Reserve CPU time on integrated graphics (`integratedWorkerHeadroom`) | Off | Experimental cap on automatic terrain workers for Intel integrated graphics running Vulkan when Java sees more than eight logical processors. A manual Sodium thread count wins. |

The [renderer hooks](src/main/java/dev/sodiumintel/mixin) also cover terrain face visibility, upload batching, transfer barriers, pipeline caching and deferred resource destruction. The asynchronous destruction queue uses soft budgets of 256 MiB on unified memory and 512 MiB on discrete graphics. An entire batch can cross the threshold. The counter tracks logical buffer sizes, so it cannot tell you how much physical GPU memory is resident. Uploads and reclamation can still stall.

## Diagnose a problem

Run `/sodiumintel capture start 60` while in a world. The duration accepts 5–120 seconds. Use `/sodiumintel capture stop` to finish early. The chat summary reports frame spikes and garbage collection activity and points to the saved capture.

For a suspected LightCPU regression, restart with one JVM argument at a time. For example, `-Dsodiumintel.disableCompactForest=true` bypasses compact visibility. Other switches use the same prefix and suffix with `disableChunkIndex`, `disableAmbientPlan`, `disableQualifierScan`, `disableColorViews`, `disableSamplerViews`, `disablePhaseNames` or `disableCompactTexels`. Remove the argument after testing.

Include the GPU, driver, OS, Java build, heap settings, collector, mod versions, shader preset, resolution, render distance and reproduction steps in your report. Redact usernames, private paths, server addresses and tokens. For visual bugs, include matched screenshots and the time of day.

## Build and contribute

Use JDK 25 and the included Gradle wrapper. Run `.\gradlew.bat test jar sourcesJar` on Windows or `sh gradlew test jar sourcesJar` on Linux or macOS. Look in `build/libs` for the artifacts. See the [test report](BENCHMARKS.md) for optional fixtures and skipped tests.

Development will continue. Priorities include tracing chunk-loading spikes, separating Vulkan waits from JVM pauses, testing more Intel GPUs and drivers, and checking future Sodium and Iris releases. There is no release schedule yet.

## License and credits

Emilio maintains this independent project under the [MIT License](LICENSE). It is unaffiliated with Intel, Mojang, Microsoft, Fabric, Sodium and Iris. Minecraft, external mods and Javier Garduño's MakeUp Ultra Fast are distributed separately under their own terms. The Gradle wrapper is distributed under [Apache 2.0](https://github.com/gradle/gradle/blob/master/LICENSE).
