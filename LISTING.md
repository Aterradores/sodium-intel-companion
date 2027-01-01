# Sodium Intel Companion

Experimental client mod for Minecraft Java 26.3, Java 25, Fabric and Sodium. It tunes Vulkan terrain uploads and CPU work on supported Intel drivers. Alpha.25 targets large terrain buffer migrations on the UHD 620 with Mesa ANV.

Install [Fabric API](https://modrinth.com/mod/fabric-api), [Sodium](https://modrinth.com/mod/sodium) 0.9.4 and the main Sodium Intel Companion JAR. Iris and shader packs are optional. [Java Runtime Companion 0.5.0](https://github.com/Aterradores/java-runtime-companion/releases/tag/v0.5.0) adds JVM diagnostics and frame pressure signals. The two mods can be installed separately.

The larger initial terrain reservation can increase load-time stalls. Results vary by scene. See [installation](https://github.com/Aterradores/sodium-intel-companion#install-on-the-client), [measurements](https://github.com/Aterradores/sodium-intel-companion/blob/main/PHASE-6.md) and [known limitations](https://github.com/Aterradores/sodium-intel-companion/blob/main/PHASE-6.md#limits).
