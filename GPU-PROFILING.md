# Experimental Vulkan capture

For Minecraft 26.3 on the Windows Vulkan client. The tested system is an Intel UHD 620. Add the JVM option `-Dsodiumintel.gpu=true` before launch. For Iris 1.12.3 and Sodium 0.9.4 group markers, also use `-Dsodiumintel.gpu.detail=true`. Both are off by default. Use a separate instance for measurements.

1. Load a world and let resources settle.
2. Run `/sodiumintel gpu start 120` (1 to 240 seconds). Check `/sodiumintel gpu status`.
3. Use `/sodiumintel gpu report` for a retained snapshot or `/sodiumintel gpu stop` to stop early. A snapshot is a CSV, and reporting an inactive capture shows the last export status. Allow the writer to finish before starting another capture.
4. Look in the instance's `sodium-intel-gpu` folder. Run `python summarize.py path/to/capture.csv` with Python 3.10+ for whole-capture JSON. Output is created exclusively, so choose a new filename when reprocessing. The optional JVM setting `-Dsodiumintel.gpu.autoSeconds=120` starts one recording when a world is visible.
5. To disable, remove the GPU flags and restart. Never install two Companion builds together.

## How to read the CSV

Join by submission within one file. A submission can span several command buffers and frame boundaries. Host timestamps are Java monotonic nanoseconds. GPU durations are device-clock deltas. They are not absolute points on the host clock. For scope rows, frame means the command buffer's opening frame. Map waits using the target submission, not the current frame. Rows can arrive out of order.

| Event | Meaning of x and y |
|---|---|
| device / queue | Logical device and graphics queue addresses / queue family and encoder timeline handle |
| clock | Valid timestamp bits and raw IEEE-754 bits of the nanosecond period |
| frame | Highest threshold reached in ms (50, 100, 250, 500, 1000) and host time since previous callback |
| submit | Known completed index and timeline handle at submission close |
| wait / timeout | Last known completed index before and after the backend call, excluding polls and already satisfied waits |
| commands or named scope | Command buffer address and host readback time. CPU duration measures recording, including nested work. A negative GPU duration is unavailable. |
| arena / arenaReuse | Requested and returned buffer bytes. A zero submission ID means no command buffer was open. |
| staging | Mapped staging enqueue bytes accumulated by frame, not measured bus traffic |
| late | Deferred retrieval attempts and reserved field |
| counters | Skipped attempts and overwritten history rows. The CPU and GPU columns here hold errors and incomplete samples, not durations. |

The ring retains the last 262,144 events plus metadata. Markers can be skipped if a group starts outside an instrumented buffer or query capacity is exhausted. Skipped and incomplete counters can describe the same scope. Shutdown and stop never wait for the outstanding samples. TOP-to-BOTTOM intervals are inclusive and can overlap, particularly shadow terrain inside the shadow renderer. Do not add them together. Individual leaves, shader ALU, filtering and all GPU engines are not isolated. A wait proves host blocking, not that the GPU was continuously busy.
