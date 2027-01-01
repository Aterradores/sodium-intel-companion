# LightCPU 1 test report

Historical results for 0.5.1-alpha.1. See [Phase 6](PHASE-6.md) for the 0.5.2-alpha.25 measurements on Linux.

**Question.** Does LightCPU 1 reduce CPU time and Java allocation while preserving LightWind 1's rendering behavior?

**Finding.** Allocation rates fell in both scenes. Pooled process CPU time per frame also fell, but one run in each pair got worse. The fixed scene had 10 more frames over 50 ms. We need more independent runs before drawing conclusions about typical gameplay.

## Build and test coverage

The public 0.5.1-alpha.1 package updates the Fabric version and contact metadata. All 98 compiled mod classes matched the tested LightCPU 1 classes byte for byte. The game measurements below come from the lab build. We did not repeat the full benchmark after packaging.

| Check | Result | Scope |
|---|---|---|
| Gradle tests without external fixtures | 82 passed, 10 skipped | Expected coverage from the public source tree |
| Gradle tests with local shader fixtures | 92 passed, none skipped | Includes shader source regression checks |
| Client reload with and without Iris | Zero reported mismatches in both checks | Short smoke tests, no prolonged stability claim |
| Iris draw diagnostics | 7,703 draws checked, 5,949 with no active uniform fields for the plan | These draws still ran. The count does not measure eliminated draws. |
| Compact visibility | 581 snapshots, no expansion in the diagnostic sample | Unit tests separately exercise expansion, traversal, snapshot isolation and signed integer boundaries |
| Temporary Iris structures | 7,534 texel maps with at most one entry observed, 8,639 color lists with 18,468 targets | Usage counts cannot establish time saved |
| Loop inspection | No empty loops found among 53 inspected | A loop with a body can still spend time waiting |

**Known issue.** A synthetic test of the legacy PacedBufferQueue in [DestructionPacingPolicy](src/main/java/dev/sodiumintel/DestructionPacingPolicy.java) overflowed the signed byte counter when adding one to Long.MAX_VALUE. This queue was inactive in the tested asynchronous path. The isolated fix is absent from this Alpha. The synthetic case does not establish an in-game failure.

## Setup and controls

- Windows, Intel UHD Graphics 620, driver 31.0.101.2141, Vulkan, 960 × 540, two chunk workers, 260 FPS cap.
- Temurin 25.0.5.1+2, G1, `-Xms2G -Xmx4G`. Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.168.0+26.3, Sodium 0.9.4, Iris 1.12.3, MakeUp Ultra Fast 9.6b on Medium.
- A = LightWind 1 with G1. B = LightCPU 1 with G1. Z = LightCPU 1 with ZGC. Separate processes ran sequentially with independent world copies. AC power and the power plan were checked at the start and end of each run.
- **Fixed camera** — A/B/Z then Z/B/A. Oak canopy, eight chunks, 179 visible sections, 18 seconds of warm-up per process, three 75-second intervals per process. Checks covered focus, completed uploads and stable section counts.
- **Flight** — A/Z/B then B/Z/A. Two 2,400-tick trips per build over pregenerated terrain at 12 chunks. Server timing affected elapsed time. The route was controlled, but chunk work varied.

## Pooled results with G1

| Metric | Fixed A | Fixed B | Flight A | Flight B |
|---|---:|---:|---:|---:|
| Frames | 13,033 | 13,005 | 8,397 | 8,606 |
| Average FPS | 28.96 | 28.90 | 34.97 | 35.84 |
| Process CPU time per frame (ms) | 11.94 | 11.31 | 94.44 | 90.48 |
| Average logical cores used | 0.346 | 0.327 | 3.302 | 3.243 |
| Process allocation (MiB/s) | 6.29 | 5.15 | 144.76 | 142.53 |
| Render thread allocation (MiB/s) | 5.85 | 4.73 | 27.01 | 23.75 |
| 99th percentile frame time (ms) | 40.03 | 39.74 | 55.86 | 54.09 |
| Worst frame (ms) | 135.28 | 126.24 | 186.32 | 163.21 |
| Frames over 50 ms | 18 | 28 | 183 | 167 |
| Frames over 75 ms | 5 | 2 | 38 | 35 |
| Longest GC pause (ms) | 100.92 | 99.25 | 89.15 | 81.72 |
| Total GC pause time (ms) | 416.49 | 231.61 | 2,782.92 | 2,522.57 |

Process CPU time adds work across threads, including the integrated server. It can exceed elapsed frame time. Allocation measures the rate at which Java creates objects, not the amount of live memory. Spike counts are cumulative across thresholds.

The paired CPU changes were **+1.11% and −11.43%** under the canopy and **−11.90% and +4.23%** in flight. Thousands of frames from two processes do not amount to thousands of independent trials. We measured neither electrical power nor input-to-display latency. These tests do not isolate the benefit of any single optimization.

### Why stutter remains an open problem

The worst LightCPU flight frame lasted 163.21 ms. Instrumented Vulkan waits accounted for 27.5 ms and the estimated GC overlap was zero. The worst ZGC frame lasted 163.62 ms with 20.7 ms of recorded Vulkan waits and no observed GC overlap. The counters leave most of both frames unexplained.

A separate collector comparison added `-XX:+UseZGC -XX:SoftMaxHeapSize=2G` to the same heap settings in place of G1. LightCPU's pooled CPU time per frame rose 4.46% under the canopy and 5.78% in flight relative to LightCPU with G1. The longest measured pauses fell to 0.029 ms and 0.125 ms respectively. Frames over 75 ms fell from 2 to 0 and from 35 to 6. Peak resident memory across flight processes rose from 3,795 to 4,171 MiB. The mod leaves collector selection to the launcher. A single exploratory Shenandoah flight was insufficient for a recommendation.

## Visual checks

We cleared the render targets, accumulated 64 frames of history and controlled time, interpolation and test randomness. Both builds matched on geometry, camera matrices, 179 visible sections and seven captured GLSL programs before Vulkan compilation. Repeating LightWind in fresh processes gave a reference for run-to-run variation.

| Whole-image comparison (518,400 pixels) | LightWind repeat vs. LightWind | LightCPU vs. LightWind |
|---|---:|---:|
| Different pixels at phase 32.0 | 8 | 8 |
| Different pixels at phase 32.5 | 45 | 53 |
| Largest channel difference out of 255 | 16 | 16 |
| Pixels whose change between phases differed | 53 | 61 |

The images differed slightly. The motion comparison includes the entire image, so it cannot isolate leaf motion. Two phases on one driver cannot rule out flicker, lighting artifacts or regressions elsewhere.

## Reproducing the checks

Start with the [build instructions](README.md#build-and-contribute). To run the optional tests, supply both Gradle properties with locally obtained inputs.

- `-Pao_test_resources=<directory>` expects `makeup/ao-9.6b.glsl` and `makeup/ao-9.6b-iris-1.12.3.glsl` under that directory.
- `-Plightwind_fixtures=<directory>` points to matching GLSL dumps from Iris.

The repository excludes third-party shaders, the private benchmark harness, world, historical control binary and raw captures. The public test suite alone cannot reproduce the table. For an independent comparison, use identical profile copies with and without the Companion JAR, alternate launch order, warm up each scene and record the same route with `/sodiumintel capture start 60`. Report each run separately, including regressions. That experiment compares against stock Sodium and answers a different question from the table above.
