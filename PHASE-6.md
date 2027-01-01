# Phase 6 on Intel UHD 620

[Install](README.md#install-on-the-client) · [Run data](phase-6.csv) · [Driver profiles](PERFILES.md)

**The largest measured Vulkan submission during movement fell from 91.49 to 9.92 ms.** The two Phase 6 runs averaged 18.90 FPS 1% low, up from 18.02 FPS. Neither run reached the 30 FPS 1% low target. Mean time from event polling to the start of presentation increased by 0.23 ms.

## What was measured

- A ran Sodium Intel Companion 0.5.2-alpha.24 and Java Runtime Companion 0.4.0. B ran 0.5.2-alpha.25 and 0.5.0. Both companions changed together. No stock Sodium baseline was tested in this series.
- Intel Core i5-8250U with a 15 W sustained power limit, Intel UHD 620, Arch Linux, Mesa ANV 26.3.3 and Java 25.0.5.1 with G1. Three background workers, 1536–4096 MiB heap, 12 ms GC pause target, 512 MiB code cache and two JIT compiler threads.
- Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.170.0, Sodium 0.9.4, Iris 1.12.3, Continuity 3.0.1, ETF 7.2.11 and EMF 3.3.17. Patrix 32x Basic and MakeUp Ultra Fast 9.6b Low (`shadowless_low`), 1366 × 768, 12 chunks of render distance, 8 of simulation, VSync off.
- Each session used a separate JVM and fresh world with the same seed (620363), initial driver cache and observer. After 30 s of warm-up, the client moved and turned through new terrain with 213 entity spawns over 120 s. The route mostly crossed water and ended near islands. The four runs contain 17,515 frames.

| Run | FPS | 1% low | Frame p99 (ms) | Frames >45 ms | Max submit (ms) | G1 total (ms) | Poll to present (ms) |
|:--|--:|--:|--:|--:|--:|--:|--:|
| A1 | 36.40 | 17.96 | 48.54 | 77 | 91.27 | 1311.48 | 24.59 |
| B1 | 36.69 | 19.84 | 45.25 | 46 | 9.92 | 1372.05 | 24.39 |
| B2 | 36.16 | 17.95 | 49.17 | 78 | 2.75 | 1287.28 | 25.17 |
| A2 | 36.70 | 18.08 | 45.72 | 54 | 91.49 | 1589.22 | 24.51 |

Each run has equal weight. The 1% low is 1000 divided by the mean duration in milliseconds of the slowest 1% of frames, rounding the frame count up. The p99 uses the nearest rank. Totals above 45 ms across both sessions fell from 131 to 124. Mean FPS went from 36.55 to 36.42. Average frame p99 went from 47.13 to 47.21 ms. The second pair regressed. None of the eight 30 s windows in B reached 30 FPS 1% low.

## Limits

**World loading.** The larger geometry buffer trades 288 MiB of initial capacity for fewer reallocations during movement. In a separate startup test, the first submit after a 320 MiB reservation took 129.01 ms while the world loaded. Another launch kept the original 32 MiB and recorded a 62.54 ms submit during warm-up. That launch did not record free memory at the decision point. The time spent in `vkQueueSubmit2KHR` on the host includes any descheduling or overlapping GC. It does not measure GPU execution time.

**Java.** Mean G1 pause time per route fell by 8.32%. Only A2 included a remark, cleanup and eight mixed collections, totaling 252.01 ms. Young-only collection time was similar overall. A separate experiment with `-XX:NewSize=160m` raised p95 pause duration. The mods leave JVM flags unchanged.

**Response.** Poll to present covers `RenderSystem.pollEvents` to entry into `GpuSurface.present`. It excludes time before polling and physical display latency. Of the 124 long frames in B, 93 had neither a G1 overlap nor a submit over 10 ms. CPU scheduling samples overlapped most of these frames. Temporal overlap alone cannot establish a cause.

**Validation.** In a separate verification run, 270,240 palette conversions matched the original indices and palette order. The integrated server saved and reopened a test world with two persistent entities. An initial check without Java Runtime Companion returned a null entity. Both UUIDs remained on disk and a repeat recovered both on the first lookup. No change to game save or tick behavior was made. A separate fixed-camera check at 854 × 480 and five chunks retained the visible surfaces and entity after pack reload. That scene does not exercise the 12-chunk allocation.

## Tested files

| Client mod | SHA-256 |
|:--|:--|
| `sodium-intel-companion-0.5.2-alpha.25+linux-anv.jar` | `b6675421e6845de3a21d7cf3cec14f7cf564f023163eece4d8cb404f6c4e1e3b` |
| `java-runtime-companion-0.5.0+mc26.3.jar` | `47109b9216a432b036a92ab6f82b5366078ed04e2605b67d6a41c9b2fa833dac` |
