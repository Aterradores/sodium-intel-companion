# Rendering changes and diagnostic switches

[Current installation](README.md) · [Alpha.25 measurements](PHASE-6.md) · [Driver profiles in Spanish](PERFILES.md)

## 0.5.2 alpha series

Alpha.25 adds **Terrain buffer growth on ANV**. On UHD 620 (0x5917) with Sodium 0.9.4, an active Patrix CTM index, 12 chunks of view distance, 16 GiB of physical memory and at least 2 GiB free, the first empty terrain geometry arena starts at 320 MiB. It trades a larger initial reservation for fewer live mesh migrations. Later allocations, index buffers and Vulkan synchronization follow Sodium and Minecraft. Set the option to Off and restart to recover the original growth policy.

Alpha.24 uses the optional Java Runtime Companion SPI to sample SDL input later when CPU work and a recurring Vulkan wait share the frame. It uses the smallest available margin across three frames and keeps a 2.5 ms reserve. The mixed predictor allows up to 6.5 ms before polling when all three samples have at least 7 ms of slack. Above 20 ms of CPU-side work, it caps the allowance at 2 ms and drops it entirely above 25 ms. Use `-Dsodiumintel.disable_responsive_pacing=true` for the Alpha.23 predictor. The two predictors share a single sleep. This additional path stays off during critical pressure, immediately after GC, under VSync or an FPS cap, and in GPU power saving mode. Without the provider, the original timing policy remains active. Use `-Dsodiumintel.disable_mixed_pacing=true` to isolate the change. The `/sodiumintel status` counter reports frames for which the extra predictor set the budget.

Alpha.22 reduces draw allocations on Intel Mesa ANV with Iris 1.12.3. It reuses render-pass descriptions and texture names while looking up live Vulkan resources in Iris. MakeUp Ultra Fast 9.6b Low skips cloud samples with zero remaining influence in the sky and water programs. The pass index keeps the 40 most recently used descriptions. Set `override.ANV_CLOUDS=false` to disable sky and water optimizations independently of terrain and ambient occlusion. The separate G1 benchmark profile is optional. The mod leaves the launcher and JVM arguments unchanged.

The optional [Java Runtime Companion bridge](PERFILES.md) samples pressure once per ANV pacing frame. Only the periodic display-mode check for **GPU power saving** can wait one eligible frame. The initial check and Vulkan synchronization are unchanged. The small API JAR in `libs/` is for compilation and tests only. Install the full provider in `mods/` only if you want this integration.

Alpha.21 checks short particle movements on Intel Mesa ANV. It skips the collision iterator only for a clear path through vanilla air with no possible protruding block shape. It also specializes two exact Iris 1.12.3 color mipmap programs while preserving exposure and bloom levels. Set `override.AMBIENT_PLAN=false` for the original collision path or `override.ANV_BLOOM=false` for the original bloom, TAA and color mipmap programs, then restart. Render resolution, particle density, input timing and the launcher configuration are unchanged.

Alpha.20 passes block coordinates directly to the captured biome manager for the vanilla ambient particle layer. Unsupported layer shapes fall back to Minecraft. Particle spawning and shaders are unchanged. Set `override.AMBIENT_PLAN=false` and restart to disable the ambient plan and lazy collision shapes. The mod does not change JVM settings.

Alpha.19 targets the exact MakeUp 9.6b Low programs on Iris 1.12.3 with Intel Mesa ANV. A fragment quad shares 12 bloom samples when supported. The base color and temporal history stay per pixel. TAA fetches eight adjacent texels. Ambient occlusion reuses center depth and preserves all five pairs of offsets. Disable ANV_BLOOM for original bloom and TAA or ANV_DBAO for original AO. Restart after changes.

On Intel Mesa ANV, Alpha.18 skips wind at zero weight and reuses a single rotation for all four MakeUp Low shadow samples. It also defers collision shape creation on the render thread until a partial block needs it. Disable ANV_TERRAIN or AMBIENT_PLAN respectively and restart to opt out. No launcher arguments are changed.


On Intel Mesa ANV, Alpha.16 enables the existing ambient particle sampler, compact fallback visibility, Iris views, shader resource plans, draw uniforms and Vulkan binding plans. Each can be disabled independently in [PERFILES.md](PERFILES.md). Windows defaults are unchanged.

On Intel Mesa ANV, Alpha.15 moves up to 2 ms more of a sustained GPU wait ahead of input sampling. It also adds two options under **Video Settings → Intel**. Restart Minecraft after changing them.

- **GPU power saving** is off by default. Enabling it targets twice the refresh rate in uncapped gameplay. A single sleep before input polling limits surplus frames. It can increase response time. It defers to VSync and the game’s frame limit.
- **Patrix connected textures** is automatic with Continuity 3.0.1+26.3, Entity Texture Features and Entity Model Features. On Fabric Renderer API 17.0.23+79385d0b5d it caches up to 64 exact UV centers per worker-local transform. Changing the finder or reloading resources invalidates the cache. It also snapshots the registered reset keys in order and invokes the original reset action for each. It narrows the candidate rules on a cache miss while preserving priority, multipass handling and other packs’ rules. It never rewrites textures or shader packs. See [pack detection and testing](PERFILES.md#texturas-conectadas-de-patrix).

The following Alpha.14 controls remain available.

- **Sodium terrain without shaders** specializes the original 0.9.4 terrain shader for the selected texture filter. It skips fog math only when both fog contributions and the section fade are zero. RGSS keeps Sodium’s original sampling.
- **MakeUp light shafts** skips depth reads with zero contribution in matched 9.6b programs. The cutout optimization now covers Low and the optional Balanced preset. It preserves the four shadow samples.
- **Asynchronous Sodium visibility** stores visible sections in compact columns and reuses per-thread space for Sodium’s native traversal. The worker and renderer keep distinct snapshots. For a matching origin and stride, only changes between the two frozen sets of columns update the native tree and its summaries. This path requires Sodium 0.9.4, at most 288 blocks of search distance and a supported world height. Patches and outlying writes use the original hierarchy.
- **Adaptive input timing** moves part of a recurring Vulkan wait ahead of SDL input polling. It observes the existing submit wait and leaves synchronization, the driver and the kernel unchanged. It stands down while capped, using VSync, in menus, during sustained CPU pressure or without recurring GPU waits. Use `/sodiumintel status` to see the number and mean duration of these waits. These counters are diagnostic and do not measure display latency.

To restore the previous scheduling and Sodium paths, disable **Adaptive input timing**, **Asynchronous Sodium visibility** and **Sodium terrain without shaders**, then restart. Disable the MakeUp terrain, light shafts, bloom, ambient occlusion and cloud switches to keep the original Low shader programs. For frame captures on Linux, launch with `-Dsodiumintel.capture=true`.

## LightCPU 1 and LightWind 1 (historical)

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
