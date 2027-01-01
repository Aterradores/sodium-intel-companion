<a href="assets/naturecore.png"><img src="assets/naturecore-icon.png" alt="NatureCore, the Sodium Intel Companion logo" width="128" height="128" align="right"></a>

# Sodium Intel Companion

**0.5.2-alpha.25+linux-anv** · Fabric · Minecraft Java 26.3 · Java 25 · Client only

Sodium Intel Companion tunes terrain uploads, visible section tracking and frame timing for Intel Vulkan drivers. The new terrain allocation targets the UHD 620 on Linux with Mesa ANV. The mod also supports the existing Windows driver profile.

[Download Alpha.25](https://github.com/Aterradores/sodium-intel-companion/releases/tag/v0.5.2-alpha.25) · [Phase 6 measurements](PHASE-6.md) · [Guía en español](PERFILES.md) · [Report an issue](https://github.com/Aterradores/sodium-intel-companion/issues)

## Install on the client

1. Create a separate Minecraft 26.3 profile with Java 25 and [Fabric Loader](https://fabricmc.net/use/installer/) 0.20.1 or later. Back up any world you intend to test.
2. Add [Fabric API](https://modrinth.com/mod/fabric-api) and [Sodium](https://modrinth.com/mod/sodium) 0.9.4 for 26.3. The manifest accepts Sodium 0.9.3, which skips version-specific optimizations.
3. Close Minecraft, remove older Sodium Intel Companion JARs and put `sodium-intel-companion-0.5.2-alpha.25+linux-anv.jar` in `mods/`. Keep Sodium itself installed. Leave the developer API, sources and source archives outside `mods/`.
4. Select Vulkan, restart, enter a world and run `/sodiumintel status`. The **Intel** page under **Video Settings** shows the driver profile and individual switches. Restart after changing overrides.

## Recommended companion

**[Java Runtime Companion 0.5.0](https://github.com/Aterradores/java-runtime-companion)** is optional. On a 26.3 client, add [`java-runtime-companion-0.5.0+mc26.3.jar`](https://github.com/Aterradores/java-runtime-companion/releases/tag/v0.5.0) alongside this mod to see JVM pauses and integrated server tick times in `/jrt report`. The bridge reads runtime pressure once per eligible ANV frame. It can postpone a periodic power-saving check for one frame. The original timing policy remains available when the provider is absent.

Java Runtime Companion also works independently on a Fabric server. Keep Sodium Intel Companion on the client. Neither project requires the other at runtime.

## What changed in Alpha.25

On Intel UHD 620 (0x5917) with Mesa ANV, Sodium 0.9.4, an active Patrix connected-texture index and exactly 12 chunks of view distance, the first empty terrain buffer can start at 320 MiB instead of 32 MiB. The change requires at least 16 GiB of RAM and 2 GiB free. It leaves later growth, index buffers and Vulkan synchronization intact. The larger reservation can move a stall to world loading.

Disable **Terrain buffer growth on ANV** and restart, or use `-Dsodiumintel.disable_anv_geometry=true` to restore the original allocation.

### Optional shaders and packs

For the tested setup, install Iris 1.12.3, MakeUp Ultra Fast 9.6b with [Low](anv-low.txt), Patrix 32x Basic, Continuity 3.0.1, Entity Texture Features 7.2.11 and Entity Model Features 3.3.17. Use the builds for Minecraft 26.3. Acquire the shader, pack and other mods separately. See [pack detection](PERFILES.md#texturas-conectadas-de-patrix) for the exact conditions.

### What the tests show

On one i5-8250U laptop, the largest measured `vkQueueSubmit2KHR` call during movement fell from 91.49 to 9.92 ms. The paired mods averaged 36.42 FPS with 18.90 FPS 1% low, compared with 36.55 and 18.02 in Phase 5. The second run regressed and mean input polling to presentation increased by 0.23 ms. These runs compare two versions of both companions. They cannot establish a gain over stock Sodium.

[Four runs and limits](PHASE-6.md) · [Change history](HISTORY.md) · [Historical LightCPU results](BENCHMARKS.md) · [GPU profiling](GPU-PROFILING.md)

## Build and contribute

Use a full JDK 25. The Gradle wrapper pins Gradle 9.8.2 and the project uses Loom 1.19.7.

```sh
./gradlew build test
python3 -B -m unittest discover -v
```

On Windows use `gradlew.bat build test`. Outputs are in `build/libs/`. The small `libs/java-runtime-companion-0.5.0+mc26.3-api.jar` provides only the optional bridge contract for compilation and tests. Gradle excludes it from the runtime JAR. Continuity is a compile-only dependency. The integration tests for third-party shaders need local fixtures.

For reports, include the driver, mod versions, preset, resolution and steps to reproduce. Remove private paths, tokens and server addresses from logs before sharing.

## License and credits

Emilio maintains this independent project under the [MIT License](LICENSE). It is unaffiliated with Intel, Mojang, Microsoft, Fabric, Sodium and Iris. Minecraft, external mods and Javier Garduño's MakeUp Ultra Fast are distributed separately under their own terms. The Gradle wrapper is distributed under [Apache 2.0](https://github.com/gradle/gradle/blob/master/LICENSE).
