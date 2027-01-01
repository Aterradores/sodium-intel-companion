package dev.sodiumintel;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.sodiumintel.DriverPlan.Feature;
import dev.sodiumintel.IntelSettings.Mode;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.sodiumintel.mixin.FrontendGpuDeviceAccess;
import net.caffeinemc.mods.sodium.client.compatibility.environment.probe.GraphicsAdapterInfo;
import net.caffeinemc.mods.sodium.client.compatibility.environment.probe.GraphicsAdapterProbe;
import net.caffeinemc.mods.sodium.client.compatibility.environment.probe.GraphicsAdapterVendor;
import net.caffeinemc.mods.sodium.client.platform.windows.api.d3dkmt.D3DKMT;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IntelHardware {
    private static final int INTEL_VENDOR_ID = 0x8086;
    private static final Pattern VULKAN_API_VERSION = Pattern.compile("(?:^|\\s)(1)\\.(\\d{1,2})\\.(\\d{1,4})(?=$|[\\s,;)])");
    private static final Pattern WDDM_DRIVER_VERSION = Pattern.compile("\\b(\\d{2})\\.(\\d{1,2})\\.(\\d{3})\\.(\\d{4,5})\\b");
    private static final Pattern DISCRETE_ARC_NAME = Pattern.compile(
            "\\barc(?:\\(tm\\)|™)?\\s+(?:pro\\s+)?(?:a[357]\\d{2}m?|b[57]\\d{2}m?|a[3456]0m?|b[56]0m?)\\b");
    private static final Pattern CORE_ULTRA_ARC_IGPU_NAME = Pattern.compile(
            "\\barc(?:\\(tm\\)|™)?\\s+(?:1\\d{2}[vt]?|b3[79]0)\\b");
    private static final Pattern XE_LP_UHD_NAME = Pattern.compile("\\buhd\\s+graphics\\s+p?7\\d{2}\\b");
    private static final Pattern GEN9_NAME = Pattern.compile(
            "\\b(?:u?hd|iris(?:\\(r\\))?(?:\\s+(?:plus|pro))?)\\s+graphics\\s+p?[56]\\d{2}\\b");
    private static final Pattern GEN11_TOKEN = Pattern.compile("\\b(?:icl|jsl|ehl|gen11)\\b");
    private static final Pattern XE_LP_TOKEN = Pattern.compile("\\b(?:tgl|rkl|adl|rpl|xe-lp|1[1-4]th\\s+gen)\\b");
    private static final Pattern CORE_ULTRA_TOKEN = Pattern.compile("\\b(?:mtl|arl|lnl|ptl|xe-lpg|xe2|core\\s+ultra)\\b");
    private static final Pattern GEN9_TOKEN = Pattern.compile("\\b(?:skl|kbl|cfl|whl|cml|glk|apl|gen9(?:\\.5)?)\\b");
    private static final Pattern DISCRETE_DG_TOKEN = Pattern.compile("\\b(?:dg1|dg2|alchemist|battlemage)\\b");

    private static final Profile UNAVAILABLE = new Profile(
            "—", "—", "—", "", false, false, false, false,
            Architecture.UNKNOWN, DriverBranch.OTHER, VulkanVersion.UNKNOWN, 0,
            false, false, false);

    private static volatile CachedDevice cache = new CachedDevice(null, UNAVAILABLE, 0L);

    private IntelHardware() {
    }

    // Callers run on the render thread. Re-evaluate only when the active device changes.
    public static boolean cachedIntelVulkan(Feature feature) {
        CachedDevice snapshot = cache;
        return RenderSystem.isOnRenderThread() && snapshot.allows(feature)
                && snapshot.device() == RenderSystem.tryGetDevice();
    }

    /** Thread-safe check for shader/pipeline compiler workers (never requires render thread). */
    public static boolean allows(Feature feature) {
        return cache.allows(feature);
    }

    public static boolean allows(GpuDevice device, Feature feature) {
        var snapshot = cache;
        if (snapshot.device() == device) return snapshot.allows(feature);
        var profile = identifyDevice(device);
        return profile.intelVulkan() && profile.sessionPlan().has(feature);
    }

    /** Safe on Iris compiler workers after the live device probe. */
    public static boolean anvShaders() {
        return cache.profile().driverBranch() == DriverBranch.MESA_ANV
                && IntelSettings.startup().mode() == Mode.LINUX_ANV;
    }

    public static Profile current() {
        return currentDevice().profile();
    }

    public static boolean currentAllows(Feature feature) {
        return currentDevice().allows(feature);
    }

    static boolean transferAllowed(Feature feature) {
        var snapshot = currentDevice();
        return snapshot.allows(feature) && snapshot.profile().persistentMapping();
    }

    private static CachedDevice currentDevice() {
        GpuDevice device = RenderSystem.tryGetDevice();
        CachedDevice snapshot = cache;
        if (device != snapshot.device()) {
            Profile profile = device == null ? UNAVAILABLE : identifyLiveDevice(device);
            DriverPlan plan = profile.sessionPlan();
            long mask = 0;
            if (profile.intelVulkan()) {
                for (Feature feature : plan.enabled()) mask |= 1L << feature.ordinal();
            }
            WindPausePolicy.configure(plan.has(Feature.WIND_PAUSE));
            snapshot = new CachedDevice(device, profile, mask);
            cache = snapshot;
            if (device != null) IntelCompanion.logDriverPlan(profile, plan);
            if (profile.intel()) {
                IntelCompanion.LOGGER.info(
                        "Active GPU: {} | {} | {} | profile={} | branch={}{} | vulkan={} | deviceId={} | uma={} | discreteVram={} | ptbr={} | mapped staging={}",
                        profile.name(), profile.backend(), profile.driver(),
                        profile.architecture(), profile.driverBranch(),
                        profile.wddmDriverVersion().isEmpty() ? "" : " (" + profile.wddmDriverVersion() + ")",
                        profile.vulkanVersion().formatted(),
                        profile.deviceId() == 0 ? "—" : String.format(Locale.ROOT, "0x%04x", profile.deviceId()),
                        profile.unifiedMemory(), profile.discreteVram(), profile.ptbr(),
                        profile.persistentMapping());
            }
        }
        return snapshot;
    }

    /** Thread-safe lookup for off-thread callers (e.g. shader compiler workers). */
    public static Profile identifyDevice(GpuDevice device) {
        if (device == null) return UNAVAILABLE;
        CachedDevice snapshot = cache;
        if (snapshot.device() == device) {
            return snapshot.profile();
        }
        return identifyDeviceInfo(device.getDeviceInfo());
    }

    /** Immutable identification for shader compiler jobs; does not touch the render-thread cache. */
    public static Profile identifyDeviceInfo(DeviceInfo info) {
        return identify(info);
    }

    static Profile identify(DeviceInfo info) {
        return identify(info.vendorName(), info.name(), info.backendName(), info.driverInfo(),
                info.type(), info.features().persistentMapping());
    }

    static Profile identify(String vendor, String name, String backend, String driver, DeviceType type, boolean mapping) {
        return identify(vendor, name, backend, driver, null, type, mapping, 0, 0, null);
    }

    static Profile identify(String vendor, String name, String backend, String driver, String wddmVersion,
                            DeviceType type, boolean mapping, int deviceId, int packedVulkanApiVersion,
                            MemoryTopology memoryTopology) {
        String safeVendor = vendor == null ? "" : vendor;
        String safeName = name == null ? "" : name;
        String safeBackend = backend == null ? "" : backend;
        String safeDriver = driver == null ? "" : driver;
        DeviceType safeType = type == null ? DeviceType.OTHER : type;

        String vendorName = safeVendor.toLowerCase(Locale.ROOT).strip();
        String deviceName = safeName.toLowerCase(Locale.ROOT);
        String graphicsApi = safeBackend.toLowerCase(Locale.ROOT);
        boolean vulkan = graphicsApi.contains("vulkan");
        boolean intelVendor = vendorName.equals("0x8086") || vendorName.equals("intel")
                || vendorName.startsWith("intel ") || vendorName.startsWith("intel(");
        boolean intel = intelVendor && safeType != DeviceType.CPU && safeType != DeviceType.VIRTUAL;

        VulkanVersion vulkanVersion = vulkan
                ? (packedVulkanApiVersion != 0
                ? VulkanVersion.fromPackedApiVersion(packedVulkanApiVersion)
                : VulkanVersion.parseFromDriverInfo(safeDriver))
                : VulkanVersion.UNKNOWN;

        String resolvedWddm = normalizeWddmVersion(wddmVersion, safeDriver);

        if (!intel) {
            return new Profile(safeName, safeBackend, safeDriver, resolvedWddm, false, false, mapping, vulkan,
                    Architecture.UNKNOWN, DriverBranch.OTHER, vulkanVersion, 0, false, false, false);
        }

        // Resolve hardware architecture (PCI ID > DeviceType > GPU name).
        Architecture architecture = classifyArchitecture(deviceName, safeType, deviceId, resolvedWddm, safeDriver, vulkanVersion);
        DriverBranch driverBranch = classifyDriverBranch(safeDriver, resolvedWddm, vulkan, architecture, vulkanVersion);

        // If GPU name was generic "Intel(R) UHD Graphics" without PCI ID, refine only when WDDM version is explicit.
        if (architecture == Architecture.UNKNOWN && isGenericUhdName(deviceName)
                && safeType != DeviceType.DISCRETE && !resolvedWddm.isEmpty()) {
            if (driverBranch == DriverBranch.WINDOWS_LEGACY_21XX) {
                architecture = Architecture.GEN9_5_LEGACY;
            } else if (driverBranch == DriverBranch.WINDOWS_MODERN) {
                architecture = Architecture.XE_LP_IGPU;
            }
        }

        boolean discrete = safeType == DeviceType.DISCRETE || architecture == Architecture.ARC_DISCRETE;
        boolean integratedName = isIntegratedName(deviceName) || architecture.isIntegratedFamily();
        boolean integrated = !discrete && (safeType == DeviceType.INTEGRATED || (safeType == DeviceType.OTHER && integratedName));

        // Discrete Arc cards MUST always report discreteVram=true and unifiedMemory=false even with ReBAR.
        boolean discreteVram = discrete || (memoryTopology != null && memoryTopology.hasDedicatedVramOnlyHeap());
        boolean unifiedMemory = !discreteVram && integrated
                && (memoryTopology == null || memoryTopology.hasDeviceLocalHostVisible());

        // Re-check legacy branch if architecture was refined from UNKNOWN.
        if (driverBranch == DriverBranch.WINDOWS_MODERN && resolvedWddm.isEmpty()
                && architecture.isLegacyGeneration() && isLegacyApiLevel(vulkanVersion)) {
            driverBranch = DriverBranch.WINDOWS_LEGACY_21XX;
        }

        boolean ptbr = architecture.supportsPtbr();

        return new Profile(safeName, safeBackend, safeDriver, resolvedWddm, true, integrated, mapping, vulkan,
                architecture, driverBranch, vulkanVersion, deviceId, unifiedMemory, discreteVram, ptbr);
    }

    private static Profile identifyLiveDevice(GpuDevice device) {
        DeviceInfo info = device.getDeviceInfo();
        VulkanProbe vulkanProbe = probeVulkan(device);
        String wddmVersion = probeWindowsDriverVersion(info.name());
        int deviceId = vulkanProbe == null ? 0 : vulkanProbe.deviceId();
        int apiVersion = vulkanProbe == null ? 0 : vulkanProbe.apiVersion();
        MemoryTopology memoryTopology = vulkanProbe == null ? null : vulkanProbe.memoryTopology();
        String vendor = (vulkanProbe != null && vulkanProbe.vendorId() == INTEL_VENDOR_ID)
                ? "0x8086"
                : info.vendorName();
        return identify(vendor, info.name(), info.backendName(), info.driverInfo(), wddmVersion,
                info.type(), info.features().persistentMapping(), deviceId, apiVersion, memoryTopology);
    }

    /** Only queried when compiling a supported bloom program. */
    public static boolean fragmentQuads(GpuDevice device) {
        if (!(device instanceof FrontendGpuDeviceAccess access)
                || !(access.sodiumIntel$backend() instanceof VulkanDevice backend)) return false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var physical = backend.vkDevice().getPhysicalDevice();
            var subgroup = org.lwjgl.vulkan.VkPhysicalDeviceSubgroupProperties.calloc(stack).sType$Default();
            var properties = org.lwjgl.vulkan.VkPhysicalDeviceProperties2.calloc(stack).sType$Default()
                    .pNext(subgroup.address());
            org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceProperties2(physical, properties);
            return (subgroup.supportedStages() & VK10.VK_SHADER_STAGE_FRAGMENT_BIT) != 0
                    && (subgroup.supportedOperations() & org.lwjgl.vulkan.VK11.VK_SUBGROUP_FEATURE_QUAD_BIT) != 0;
        }
    }

    private static VulkanProbe probeVulkan(GpuDevice device) {
        if (!(device instanceof FrontendGpuDeviceAccess access)) return null;
        if (!(access.sodiumIntel$backend() instanceof VulkanDevice vulkanDevice)) return null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDevice physical = vulkanDevice.vkDevice().getPhysicalDevice();
            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceProperties(physical, props);

            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceMemoryProperties(physical, memProps);

            int heapCount = memProps.memoryHeapCount();
            int typeCount = memProps.memoryTypeCount();
            boolean[] heapHasHostVisible = new boolean[Math.max(heapCount, 1)];
            boolean hasDeviceLocalHostVisible = false;

            int umaBits = VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT
                    | VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
                    | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
            for (int i = 0; i < typeCount; i++) {
                var memType = memProps.memoryTypes(i);
                int flags = memType.propertyFlags();
                int heapIndex = memType.heapIndex();
                if (heapIndex >= 0 && heapIndex < heapHasHostVisible.length
                        && (flags & VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) != 0) {
                    heapHasHostVisible[heapIndex] = true;
                }
                if ((flags & umaBits) == umaBits) {
                    hasDeviceLocalHostVisible = true;
                }
            }

            boolean hasDedicatedVramOnlyHeap = false;
            for (int i = 0; i < heapCount; i++) {
                var heap = memProps.memoryHeaps(i);
                boolean isDeviceLocalHeap = (heap.flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0;
                if (isDeviceLocalHeap && !heapHasHostVisible[i]) {
                    hasDedicatedVramOnlyHeap = true;
                    break;
                }
            }

            return new VulkanProbe(
                    props.vendorID(),
                    props.deviceID(),
                    props.apiVersion(),
                    new MemoryTopology(hasDeviceLocalHostVisible, hasDedicatedVramOnlyHeap));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String probeWindowsDriverVersion(String deviceName) {
        try {
            var adapters = GraphicsAdapterProbe.getAdapters();
            if (adapters == null || adapters.isEmpty()) return null;

            String targetNormalized = normalizeAdapterName(deviceName);
            String singleIntelFallback = null;
            int intelCount = 0;

            for (GraphicsAdapterInfo adapter : adapters) {
                if (adapter.vendor() != GraphicsAdapterVendor.INTEL) continue;
                if (!(adapter instanceof D3DKMT.WDDMAdapterInfo wddm)) continue;
                var version = wddm.openglIcdVersion();
                if (version == null) continue;
                String versionText = version.toString();
                if (wddm.name() != null && deviceName != null && wddm.name().equalsIgnoreCase(deviceName)) {
                    return versionText;
                }
                if (!targetNormalized.isEmpty() && normalizeAdapterName(wddm.name()).equals(targetNormalized)) {
                    return versionText;
                }
                intelCount++;
                singleIntelFallback = versionText;
            }
            return intelCount == 1 ? singleIntelFallback : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String normalizeAdapterName(String name) {
        if (name == null) return "";
        return name.toLowerCase(Locale.ROOT)
                .replace("(r)", "")
                .replace("(tm)", "")
                .replace("™", "")
                .replace("®", "")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static Architecture classifyArchitecture(String deviceName, DeviceType type, int deviceId,
                                                     String wddmVersion, String driver, VulkanVersion vulkanVersion) {
        if (type == DeviceType.DISCRETE) {
            return Architecture.ARC_DISCRETE;
        }
        if (deviceId != 0) {
            Architecture byId = classifyByPciDeviceId(deviceId);
            if (byId != Architecture.UNKNOWN) {
                return byId;
            }
        }
        if (isDiscreteArcName(deviceName)) {
            return Architecture.ARC_DISCRETE;
        }
        if (isCoreUltraIntegratedName(deviceName)) {
            return Architecture.XE_CORE_ULTRA_IGPU;
        }
        if (isXeLpIntegratedName(deviceName)) {
            return Architecture.XE_LP_IGPU;
        }
        // Check Gen9.5 numbered names (including Iris Plus 640/650/655) BEFORE generic Iris Plus (Gen11).
        if (isGen9Name(deviceName)) {
            return Architecture.GEN9_5_LEGACY;
        }
        if (isGen11Name(deviceName)) {
            return Architecture.GEN11_ICL;
        }
        if (isGenericUhdName(deviceName)) {
            DriverBranch tentative = classifyDriverBranch(driver, wddmVersion, true, Architecture.UNKNOWN, vulkanVersion);
            if (tentative == DriverBranch.WINDOWS_LEGACY_21XX) {
                return Architecture.GEN9_5_LEGACY;
            }
        }
        return Architecture.UNKNOWN;
    }

    static Architecture classifyByPciDeviceId(int deviceId) {
        int id = deviceId & 0xFFFF;
        // Discrete Intel GPUs: DG1 (0x4905-0x4909), Alchemist DG2 (0x5690-0x56CF), Battlemage BMG (0xE200-0xE22F)
        if ((id >= 0x4905 && id <= 0x4909)
                || (id >= 0x5690 && id <= 0x56CF)
                || (id >= 0xE200 && id <= 0xE22F)) {
            return Architecture.ARC_DISCRETE;
        }
        // Core Ultra iGPUs: Meteor Lake / Arrow Lake (0x7D40-0x7D6F, 0x7DD0-0x7DDF),
        // Lunar Lake Xe2 (0x6420-0x64BF), Panther Lake Xe3 (0xB080-0xB0BF)
        if ((id >= 0x7D40 && id <= 0x7D6F)
                || (id >= 0x7DD0 && id <= 0x7DDF)
                || (id >= 0x6420 && id <= 0x64BF)
                || (id >= 0xB080 && id <= 0xB0BF)) {
            return Architecture.XE_CORE_ULTRA_IGPU;
        }
        // Xe-LP iGPUs (11th-14th Gen): Tiger Lake (0x9A40-0x9A7F), Rocket Lake (0x4C80-0x4C9F),
        // Alder Lake (0x4626-0x462A, 0x4680-0x46DF), Raptor Lake (0xA720-0xA721, 0xA780-0xA7AF)
        if ((id >= 0x9A40 && id <= 0x9A7F)
                || (id >= 0x4C80 && id <= 0x4C9F)
                || (id >= 0x4626 && id <= 0x462A)
                || (id >= 0x4680 && id <= 0x46DF)
                || (id >= 0xA720 && id <= 0xA721)
                || (id >= 0xA780 && id <= 0xA7AF)) {
            return Architecture.XE_LP_IGPU;
        }
        // Gen11 iGPUs: Ice Lake (0x8A50-0x8A71), Elkhart Lake (0x4541-0x4571), Jasper Lake (0x4E51-0x4E71)
        if ((id >= 0x8A50 && id <= 0x8A71)
                || (id >= 0x4541 && id <= 0x4571)
                || (id >= 0x4E51 && id <= 0x4E71)) {
            return Architecture.GEN11_ICL;
        }
        // Gen9 / Gen9.5 iGPUs: Skylake (0x1900-0x193F), Kaby Lake / KBL-R (0x5900-0x593F),
        // Coffee/Whiskey/Amber Lake (0x3E90-0x3EAF, 0x87C0, 0x87CA), Comet Lake (0x9B21-0x9BCF),
        // Apollo Lake / Gemini Lake (0x0A84, 0x1A84-0x1A85, 0x3184-0x3185, 0x5A84-0x5A85)
        if ((id >= 0x1900 && id <= 0x193F)
                || (id >= 0x5900 && id <= 0x593F)
                || (id >= 0x3E90 && id <= 0x3EAF)
                || id == 0x87C0 || id == 0x87CA
                || (id >= 0x9B21 && id <= 0x9BCF)
                || id == 0x0A84 || id == 0x1A84 || id == 0x1A85
                || id == 0x3184 || id == 0x3185
                || id == 0x5A84 || id == 0x5A85) {
            return Architecture.GEN9_5_LEGACY;
        }
        return Architecture.UNKNOWN;
    }

    private static boolean isDiscreteArcName(String deviceName) {
        return DISCRETE_ARC_NAME.matcher(deviceName).find()
                || DISCRETE_DG_TOKEN.matcher(deviceName).find()
                || (deviceName.contains("iris") && deviceName.contains("xe") && deviceName.contains("max"));
    }

    private static boolean isCoreUltraIntegratedName(String deviceName) {
        if (CORE_ULTRA_ARC_IGPU_NAME.matcher(deviceName).find()
                || CORE_ULTRA_TOKEN.matcher(deviceName).find()) {
            return true;
        }
        // Meteor Lake / Arrow Lake iGPUs are branded "Intel(R) Arc(TM) Graphics" without a discrete model number.
        return deviceName.contains("arc") && deviceName.contains("graphics") && !isDiscreteArcName(deviceName);
    }

    private static boolean isXeLpIntegratedName(String deviceName) {
        return (deviceName.contains("iris") && deviceName.contains("xe") && !deviceName.contains("max"))
                || XE_LP_UHD_NAME.matcher(deviceName).find()
                || XE_LP_TOKEN.matcher(deviceName).find();
    }

    private static boolean isGen9Name(String deviceName) {
        return GEN9_NAME.matcher(deviceName).find() || GEN9_TOKEN.matcher(deviceName).find();
    }

    private static boolean isGen11Name(String deviceName) {
        return (deviceName.contains("iris") && deviceName.contains("plus") && !GEN9_NAME.matcher(deviceName).find())
                || deviceName.contains("uhd graphics g1")
                || GEN11_TOKEN.matcher(deviceName).find()
                || (deviceName.contains("iris") && (deviceName.contains(" g4") || deviceName.contains(" g7")));
    }

    private static boolean isGenericUhdName(String deviceName) {
        return deviceName.contains("uhd graphics")
                && !GEN9_NAME.matcher(deviceName).find()
                && !XE_LP_UHD_NAME.matcher(deviceName).find()
                && !deviceName.contains("g1");
    }

    private static boolean isIntegratedName(String deviceName) {
        return deviceName.contains("uhd graphics")
                || deviceName.contains("hd graphics")
                || (deviceName.contains("iris") && !deviceName.contains("max"))
                || isCoreUltraIntegratedName(deviceName);
    }

    private static String normalizeWddmVersion(String explicitWddm, String driver) {
        String fromExplicit = extractWddmVersion(explicitWddm);
        if (!fromExplicit.isEmpty()) return fromExplicit;
        return extractWddmVersion(driver);
    }

    private static String extractWddmVersion(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher matcher = WDDM_DRIVER_VERSION.matcher(text);
        return matcher.find() ? matcher.group(0) : "";
    }

    private static DriverBranch classifyDriverBranch(String driver, String wddmVersion, boolean vulkan,
                                                     Architecture architecture, VulkanVersion vulkanVersion) {
        String lower = driver.toLowerCase(Locale.ROOT);
        if (lower.contains("mesa") || lower.contains("anv") || lower.contains("open-source")) {
            return DriverBranch.MESA_ANV;
        }
        if (lower.contains("moltenvk") || lower.contains("kosmickrisp")) {
            return DriverBranch.OTHER;
        }
        if (!wddmVersion.isEmpty()) {
            Matcher matcher = WDDM_DRIVER_VERSION.matcher(wddmVersion);
            if (matcher.matches()) {
                int major = Integer.parseInt(matcher.group(1));
                int branch = Integer.parseInt(matcher.group(3));
                int build = Integer.parseInt(matcher.group(4));
                if (branch < 101 || (branch == 101 && major <= 31 && build < 3000)) {
                    return DriverBranch.WINDOWS_LEGACY_21XX;
                }
                return DriverBranch.WINDOWS_MODERN;
            }
        }
        if (vulkan && (lower.contains("intel corporation") || lower.contains("intel driver"))) {
            if (architecture.isLegacyGeneration() && isLegacyApiLevel(vulkanVersion)) {
                return DriverBranch.WINDOWS_LEGACY_21XX;
            }
            return DriverBranch.WINDOWS_MODERN;
        }
        return DriverBranch.OTHER;
    }

    private static boolean isLegacyApiLevel(VulkanVersion version) {
        return !version.isKnown() || !version.isAtLeast(1, 3, 250);
    }

    public enum Architecture {
        GEN9_5_LEGACY(false, true, true),
        GEN11_ICL(true, true, true),
        XE_LP_IGPU(true, true, false),
        XE_CORE_ULTRA_IGPU(true, true, false),
        ARC_DISCRETE(true, false, false),
        UNKNOWN(false, false, false);

        private final boolean ptbr;
        private final boolean integratedFamily;
        private final boolean legacyGeneration;

        Architecture(boolean ptbr, boolean integratedFamily, boolean legacyGeneration) {
            this.ptbr = ptbr;
            this.integratedFamily = integratedFamily;
            this.legacyGeneration = legacyGeneration;
        }

        public boolean supportsPtbr() {
            return ptbr;
        }

        public boolean isIntegratedFamily() {
            return integratedFamily;
        }

        public boolean isLegacyGeneration() {
            return legacyGeneration;
        }
    }

    public enum DriverBranch {
        WINDOWS_LEGACY_21XX,
        WINDOWS_MODERN,
        MESA_ANV,
        OTHER;

        public boolean isWindowsWddm() {
            return this == WINDOWS_LEGACY_21XX || this == WINDOWS_MODERN;
        }

        public boolean isLegacyWindows() {
            return this == WINDOWS_LEGACY_21XX;
        }
    }

    public record VulkanVersion(int major, int minor, int patch) {
        public static final VulkanVersion UNKNOWN = new VulkanVersion(0, 0, 0);

        public static VulkanVersion fromPackedApiVersion(int apiVersion) {
            if (apiVersion == 0) return UNKNOWN;
            int major = (apiVersion >>> 22) & 0x7F;
            int minor = (apiVersion >>> 12) & 0x3FF;
            int patch = apiVersion & 0xFFF;
            return new VulkanVersion(major, minor, patch);
        }

        public static VulkanVersion parseFromDriverInfo(String driverInfo) {
            if (driverInfo == null || driverInfo.isEmpty()) return UNKNOWN;
            Matcher matcher = VULKAN_API_VERSION.matcher(driverInfo);
            if (!matcher.find()) return UNKNOWN;
            return new VulkanVersion(
                    Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)));
        }

        public boolean isKnown() {
            return major > 0;
        }

        public boolean isAtLeast(int requiredMajor, int requiredMinor) {
            return isAtLeast(requiredMajor, requiredMinor, 0);
        }

        public boolean isAtLeast(int requiredMajor, int requiredMinor, int requiredPatch) {
            if (!isKnown()) return false;
            if (major != requiredMajor) return major > requiredMajor;
            if (minor != requiredMinor) return minor > requiredMinor;
            return patch >= requiredPatch;
        }

        public String formatted() {
            return isKnown() ? major + "." + minor + "." + patch : "—";
        }
    }

    record MemoryTopology(boolean hasDeviceLocalHostVisible, boolean hasDedicatedVramOnlyHeap) {
    }

    private record VulkanProbe(int vendorId, int deviceId, int apiVersion, MemoryTopology memoryTopology) {
    }

    // One volatile snapshot per lookup. No property reads or set lookups in draw hooks.
    private record CachedDevice(GpuDevice device, Profile profile, long permissions) {
        boolean allows(Feature feature) { return (permissions & (1L << feature.ordinal())) != 0; }
    }

    public record Profile(
            String name,
            String backend,
            String driver,
            String wddmDriverVersion,
            boolean intel,
            boolean integrated,
            boolean persistentMapping,
            boolean vulkan,
            Architecture architecture,
            DriverBranch driverBranch,
            VulkanVersion vulkanVersion,
            int deviceId,
            boolean unifiedMemory,
            boolean discreteVram,
            boolean ptbr) {

        DriverPlan sessionPlan() {
            return resolvePlan(IntelSettings.initial(), IntelSettings.startup());
        }

        DriverPlan resolvePlan(IntelSettings.Values settings, DriverPlan startup) {
            Mode detected = switch (driverBranch) {
                case MESA_ANV -> Mode.LINUX_ANV;
                case WINDOWS_MODERN, WINDOWS_LEGACY_21XX -> Mode.WINDOWS_WDDM;
                case OTHER -> startup.mode();
            };
            var plan = DriverPlan.resolve(settings, detected).limitedTo(startup);
            return plan.forDevice(intelVulkan(), isWindowsWddm(), driverBranch == DriverBranch.MESA_ANV);
        }

        public boolean intelVulkan() {
            return intel && vulkan;
        }

        /** True only for integrated Intel UMA GPUs (never discrete Arc, even with ReBAR). */
        public boolean isIntegratedUma() {
            return intelVulkan() && integrated && unifiedMemory && !discreteVram;
        }

        /** True only for Intel integrated UMA GPUs running on Windows WDDM drivers. */
        public boolean isIntegratedWindowsUma() {
            return isIntegratedUma() && driverBranch.isWindowsWddm();
        }

        /** True for discrete Intel Arc GPUs with dedicated VRAM. */
        public boolean isDiscreteArc() {
            return intelVulkan() && (architecture == Architecture.ARC_DISCRETE || discreteVram);
        }

        /** True for Intel Windows legacy driver branch (31.0.101.21xx / Gen9.5-Gen11). */
        public boolean isLegacyWindowsDriver() {
            return intelVulkan() && driverBranch.isLegacyWindows();
        }

        /** True when running on Windows WDDM Intel driver (legacy or modern). */
        public boolean isWindowsWddm() {
            return intelVulkan() && driverBranch.isWindowsWddm();
        }

        public boolean supportsPtbr() {
            return ptbr;
        }

        public boolean supportsVulkan(int major, int minor) {
            return vulkan && vulkanVersion.isAtLeast(major, minor);
        }

        public String summary() {
            if (!intel) return "NON_INTEL";
            String memory = discreteVram ? "VRAM" : (unifiedMemory ? "UMA" : "UNKNOWN_MEM");
            String branch = wddmDriverVersion.isEmpty()
                    ? driverBranch.name()
                    : driverBranch.name() + "(" + wddmDriverVersion + ")";
            return architecture.name() + " | " + branch + " | Vulkan " + vulkanVersion.formatted()
                    + " | " + memory + " | PTBR=" + ptbr;
        }
    }
}
