package dev.sodiumintel;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Manages persistent disk-backed {@code VkPipelineCache} lifecycle for Intel Vulkan
 * devices, sharing Iris's cache handle via {@code vkMergePipelineCaches} when Iris is
 * present and providing a dedicated cache for RenderPearl when Iris is absent.
 */
public final class VulkanPipelineCacheBridge {
    private static final boolean DISABLED = Boolean.getBoolean("sodiumintel.disablePipelineCachePersistence");
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("sodiumintel.diagnostics");
    private static final String CACHE_DIR_OVERRIDE = System.getProperty("sodiumintel.pipelineCacheDir");

    private static final ConcurrentHashMap<VulkanDevice, ActiveCache> ACTIVE_CACHES = new ConcurrentHashMap<>();
    private static volatile long primaryRenderPearlCache;

    // Diagnostic-only compile counters (accumulated only when -Dsodiumintel.diagnostics=true).
    private static final AtomicInteger RP_PIPELINES = new AtomicInteger();
    private static final AtomicLong RP_COMPILE_NANOS = new AtomicLong();
    private static final AtomicInteger IRIS_GFX_PIPELINES = new AtomicInteger();
    private static final AtomicLong IRIS_GFX_COMPILE_NANOS = new AtomicLong();
    private static final AtomicInteger IRIS_COMPUTE_PIPELINES = new AtomicInteger();
    private static final AtomicLong IRIS_COMPUTE_COMPILE_NANOS = new AtomicLong();
    private static final AtomicInteger IRIS_MIPMAP_PIPELINES = new AtomicInteger();
    private static final AtomicLong IRIS_MIPMAP_COMPILE_NANOS = new AtomicLong();

    private VulkanPipelineCacheBridge() {
    }

    public static void onDeviceCreated(VulkanDevice device) {
        if (DISABLED || device == null) return;
        VkDevice vkDevice = device.vkDevice();
        if (vkDevice == null) return;
        PipelineCachePolicy.CacheKey key = readDeviceKey(vkDevice);
        if (key == null || !key.isIntel()) return;

        Path cachePath = resolveCacheDirectory().resolve(key.cacheFileName());
        Optional<byte[]> diskData = PipelineCachePolicy.readValidated(cachePath, key);
        long irisCache = tryGetIrisPipelineCache(device);

        if (irisCache != 0L) {
            boolean warm = false;
            int loadedBytes = 0;
            if (diskData.isPresent()) {
                byte[] bytes = diskData.get();
                long tempCache = createCache(vkDevice, bytes);
                if (tempCache != 0L) {
                    try {
                        warm = mergeInto(vkDevice, irisCache, tempCache);
                        if (warm) loadedBytes = bytes.length;
                    } finally {
                        VK10.vkDestroyPipelineCache(vkDevice, tempCache, null);
                    }
                }
            }
            ACTIVE_CACHES.put(device, new ActiveCache(vkDevice, irisCache, false, key, cachePath, warm, loadedBytes));
            primaryRenderPearlCache = irisCache;
            if (warm) {
                IntelCompanion.LOGGER.info(
                        "Loaded persistent Intel VkPipelineCache ({} KiB, merged into Iris cache) from {} [{}]",
                        formatKiB(loadedBytes), cachePath, key);
            } else {
                IntelCompanion.LOGGER.info(
                        "Initialized cold persistent Intel VkPipelineCache (attached to Iris cache) -> {} [{}]",
                        cachePath, key);
            }
            return;
        }

        boolean warm = false;
        int loadedBytes = 0;
        long ownedCache = 0L;
        if (diskData.isPresent()) {
            byte[] bytes = diskData.get();
            ownedCache = createCache(vkDevice, bytes);
            if (ownedCache != 0L) {
                warm = true;
                loadedBytes = bytes.length;
            }
        }
        if (ownedCache == 0L) {
            ownedCache = createCache(vkDevice, null);
        }
        if (ownedCache == 0L) return;

        ACTIVE_CACHES.put(device, new ActiveCache(vkDevice, ownedCache, true, key, cachePath, warm, loadedBytes));
        primaryRenderPearlCache = ownedCache;
        if (warm) {
            IntelCompanion.LOGGER.info(
                    "Loaded persistent Intel VkPipelineCache ({} KiB) from {} [{}]",
                    formatKiB(loadedBytes), cachePath, key);
        } else {
            IntelCompanion.LOGGER.info(
                    "Initialized cold persistent Intel VkPipelineCache -> {} [{}]",
                    cachePath, key);
        }
    }

    public static long activeCacheForRenderPearl(long currentCache) {
        if (currentCache != 0L) return currentCache;
        return primaryRenderPearlCache;
    }

    public static void onDeviceClosing(VulkanDevice device) {
        if (device == null) return;
        ActiveCache active = ACTIVE_CACHES.remove(device);
        if (active == null) return;
        if (primaryRenderPearlCache == active.handle) {
            primaryRenderPearlCache = 0L;
        }
        try {
            byte[] data = extractCacheData(active.vkDevice, active.handle);
            boolean saved = data != null && PipelineCachePolicy.writeAtomic(active.cachePath, active.key, data);
            if (saved) {
                IntelCompanion.LOGGER.info(
                        "Saved persistent Intel VkPipelineCache ({} KiB, startup={}, loaded={} KiB) to {}",
                        formatKiB(data.length), active.warm ? "warm" : "cold", formatKiB(active.loadedBytes), active.cachePath);
            } else {
                IntelCompanion.LOGGER.warn("Skipped saving Intel VkPipelineCache to {} (empty or invalid driver blob)",
                        active.cachePath);
            }
            logDiagnosticsIfEnabled(active);
        } finally {
            if (active.owned) {
                VK10.vkDestroyPipelineCache(active.vkDevice, active.handle, null);
            }
        }
    }

    public static boolean diagnosticsEnabled() {
        return DIAGNOSTICS;
    }

    public static void recordRenderPearlCompile(long nanos) {
        if (!DIAGNOSTICS || nanos < 0L) return;
        RP_PIPELINES.incrementAndGet();
        RP_COMPILE_NANOS.addAndGet(nanos);
    }

    public static void recordIrisGraphicsCompile(long nanos) {
        if (!DIAGNOSTICS || nanos < 0L) return;
        IRIS_GFX_PIPELINES.incrementAndGet();
        IRIS_GFX_COMPILE_NANOS.addAndGet(nanos);
    }

    public static void recordIrisComputeCompile(long nanos) {
        if (!DIAGNOSTICS || nanos < 0L) return;
        IRIS_COMPUTE_PIPELINES.incrementAndGet();
        IRIS_COMPUTE_COMPILE_NANOS.addAndGet(nanos);
    }

    public static void recordIrisMipmapCompile(long nanos) {
        if (!DIAGNOSTICS || nanos < 0L) return;
        IRIS_MIPMAP_PIPELINES.incrementAndGet();
        IRIS_MIPMAP_COMPILE_NANOS.addAndGet(nanos);
    }

    private static void logDiagnosticsIfEnabled(ActiveCache active) {
        if (!DIAGNOSTICS) return;
        IntelCompanion.LOGGER.info(
                "SODIUMINTEL_PIPELINE_CACHE_DIAG startup={} loaded_bytes={} rp_calls={} rp_ms={} iris_gfx_calls={} iris_gfx_ms={} iris_compute_calls={} iris_compute_ms={} iris_mipmap_calls={} iris_mipmap_ms={}",
                active.warm ? "warm" : "cold",
                active.loadedBytes,
                RP_PIPELINES.get(), formatMs(RP_COMPILE_NANOS.get()),
                IRIS_GFX_PIPELINES.get(), formatMs(IRIS_GFX_COMPILE_NANOS.get()),
                IRIS_COMPUTE_PIPELINES.get(), formatMs(IRIS_COMPUTE_COMPILE_NANOS.get()),
                IRIS_MIPMAP_PIPELINES.get(), formatMs(IRIS_MIPMAP_COMPILE_NANOS.get()));
    }

    private static Path resolveCacheDirectory() {
        if (CACHE_DIR_OVERRIDE != null && !CACHE_DIR_OVERRIDE.isBlank()) {
            return Path.of(CACHE_DIR_OVERRIDE);
        }
        return FabricLoader.getInstance().getGameDir().resolve("sodium-intel-cache");
    }

    private static PipelineCachePolicy.CacheKey readDeviceKey(VkDevice vkDevice) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceProperties(vkDevice.getPhysicalDevice(), props);
            ByteBuffer uuidBuffer = props.pipelineCacheUUID();
            byte[] uuid = new byte[PipelineCachePolicy.UUID_BYTES];
            for (int i = 0; i < PipelineCachePolicy.UUID_BYTES; i++) {
                uuid[i] = uuidBuffer.get(i);
            }
            return new PipelineCachePolicy.CacheKey(
                    props.vendorID(), props.deviceID(), props.driverVersion(), uuid);
        } catch (Throwable error) {
            IntelCompanion.LOGGER.warn("Could not query Vulkan physical device properties for pipeline cache", error);
            return null;
        }
    }

    private static long tryGetIrisPipelineCache(VulkanDevice device) {
        try {
            Method method = device.getClass().getMethod("iris$getPipelineCache");
            Object result = method.invoke(device);
            return result instanceof Long handle ? handle : 0L;
        } catch (NoSuchMethodException notInstalled) {
            return 0L;
        } catch (Throwable error) {
            IntelCompanion.LOGGER.warn("Could not inspect Iris VkPipelineCache handle", error);
            return 0L;
        }
    }

    private static long createCache(VkDevice vkDevice, byte[] initialData) {
        ByteBuffer nativeData = null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineCacheCreateInfo info = VkPipelineCacheCreateInfo.calloc(stack).sType$Default();
            if (initialData != null && initialData.length > 0) {
                nativeData = MemoryUtil.memAlloc(initialData.length);
                nativeData.put(initialData).flip();
                info.pInitialData(nativeData);
            }
            LongBuffer out = stack.mallocLong(1);
            int status = VK10.vkCreatePipelineCache(vkDevice, info, null, out);
            if (status != VK10.VK_SUCCESS) {
                IntelCompanion.LOGGER.warn("vkCreatePipelineCache failed (status={}, initialBytes={}); falling back to empty cache",
                        status, initialData == null ? 0 : initialData.length);
                return 0L;
            }
            return out.get(0);
        } catch (Throwable error) {
            IntelCompanion.LOGGER.warn("Error creating VkPipelineCache (initialBytes={})",
                    initialData == null ? 0 : initialData.length, error);
            return 0L;
        } finally {
            if (nativeData != null) MemoryUtil.memFree(nativeData);
        }
    }

    private static boolean mergeInto(VkDevice vkDevice, long dstCache, long srcCache) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer src = stack.longs(srcCache);
            int status = VK10.vkMergePipelineCaches(vkDevice, dstCache, src);
            if (status != VK10.VK_SUCCESS) {
                IntelCompanion.LOGGER.warn("vkMergePipelineCaches failed (status={}); continuing with cold cache", status);
                return false;
            }
            return true;
        } catch (Throwable error) {
            IntelCompanion.LOGGER.warn("Error merging persistent VkPipelineCache into Iris cache", error);
            return false;
        }
    }

    private static byte[] extractCacheData(VkDevice vkDevice, long cacheHandle) {
        ByteBuffer nativeBuffer = null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer sizeBuf = stack.mallocPointer(1);
            int queryStatus = VK10.vkGetPipelineCacheData(vkDevice, cacheHandle, sizeBuf, null);
            if (queryStatus != VK10.VK_SUCCESS) return null;
            long size = sizeBuf.get(0);
            if (size < PipelineCachePolicy.VK_HEADER_MIN_BYTES || size > PipelineCachePolicy.MAX_PAYLOAD_BYTES) {
                return null;
            }
            int intSize = (int) size;
            nativeBuffer = MemoryUtil.memAlloc(intSize);
            sizeBuf.put(0, intSize);
            int readStatus = VK10.vkGetPipelineCacheData(vkDevice, cacheHandle, sizeBuf, nativeBuffer);
            if (readStatus != VK10.VK_SUCCESS) return null;
            int actualSize = (int) Math.min(sizeBuf.get(0), intSize);
            if (actualSize < PipelineCachePolicy.VK_HEADER_MIN_BYTES) return null;
            byte[] bytes = new byte[actualSize];
            nativeBuffer.limit(actualSize);
            nativeBuffer.get(bytes);
            return bytes;
        } catch (Throwable error) {
            IntelCompanion.LOGGER.warn("Could not extract VkPipelineCache data on close", error);
            return null;
        } finally {
            if (nativeBuffer != null) MemoryUtil.memFree(nativeBuffer);
        }
    }

    private static String formatKiB(int bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1024.0);
    }

    private static String formatMs(long nanos) {
        return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
    }

    private record ActiveCache(
            VkDevice vkDevice,
            long handle,
            boolean owned,
            PipelineCachePolicy.CacheKey key,
            Path cachePath,
            boolean warm,
            int loadedBytes) {
    }
}
