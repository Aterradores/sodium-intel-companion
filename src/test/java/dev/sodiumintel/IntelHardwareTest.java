package dev.sodiumintel;

import com.mojang.renderpearl.api.device.DeviceType;
import dev.sodiumintel.IntelHardware.Architecture;
import dev.sodiumintel.IntelHardware.DriverBranch;
import dev.sodiumintel.IntelHardware.MemoryTopology;
import dev.sodiumintel.IntelHardware.VulkanVersion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntelHardwareTest {
    @Test
    void recognizesIntelButEnablesOptimizationsOnlyForVulkan() {
        var gl = IntelHardware.identify("Intel", "Intel(R) UHD Graphics 620", "OpenGL", "31.0.101.2141", DeviceType.OTHER, true);
        var vk = IntelHardware.identify("Intel Corporation", "Intel(R) UHD Graphics 620", "Vulkan", "31.0.101.2141", DeviceType.INTEGRATED, true);
        assertTrue(gl.intel() && gl.integrated());
        assertTrue(vk.intel() && vk.integrated());
        assertFalse(gl.intelVulkan());
        assertTrue(vk.intelVulkan());
        assertEquals(Architecture.GEN9_5_LEGACY, vk.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, vk.driverBranch());
        assertTrue(vk.isLegacyWindowsDriver());
        assertTrue(vk.isIntegratedWindowsUma());
        assertFalse(vk.supportsPtbr());
        assertFalse(gl.isIntegratedUma());
        assertFalse(gl.isLegacyWindowsDriver());
    }

    @Test
    void classifiesUhd620LiveRenderPearlFormatWithWddmAndVulkanProbe() {
        int vk13215 = (1 << 22) | (3 << 12) | 215;
        var profile = IntelHardware.identify(
                "INTEL",
                "Intel(R) UHD Graphics 620",
                "Vulkan",
                "1.3.215 Intel Corporation Intel driver",
                "31.0.101.2141",
                DeviceType.INTEGRATED,
                true,
                0x5917,
                vk13215,
                new MemoryTopology(true, false));

        assertEquals(Architecture.GEN9_5_LEGACY, profile.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, profile.driverBranch());
        assertEquals("31.0.101.2141", profile.wddmDriverVersion());
        assertEquals(new VulkanVersion(1, 3, 215), profile.vulkanVersion());
        assertEquals(0x5917, profile.deviceId());
        assertTrue(profile.intelVulkan());
        assertTrue(profile.integrated());
        assertTrue(profile.unifiedMemory());
        assertFalse(profile.discreteVram());
        assertFalse(profile.supportsPtbr());
        assertTrue(profile.isIntegratedUma());
        assertTrue(profile.isIntegratedWindowsUma());
        assertTrue(profile.isLegacyWindowsDriver());
        assertFalse(profile.isDiscreteArc());
        assertTrue(profile.supportsVulkan(1, 3));
        assertFalse(profile.supportsVulkan(1, 4));
    }

    @Test
    void infersLegacy21xxForGen95AndGen11FromRenderPearlDriverInfoWhenWddmUnavailable() {
        var uhd620 = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 620", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", DeviceType.INTEGRATED, true);
        var iclG7 = IntelHardware.identify(
                "INTEL", "Intel(R) Iris(R) Plus Graphics", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", DeviceType.INTEGRATED, true);
        var irisPlus655 = IntelHardware.identify(
                "INTEL", "Intel(R) Iris(R) Plus Graphics 655", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", DeviceType.INTEGRATED, true);

        assertEquals(Architecture.GEN9_5_LEGACY, uhd620.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, uhd620.driverBranch());
        assertFalse(uhd620.supportsPtbr());
        assertTrue(uhd620.isLegacyWindowsDriver());

        assertEquals(Architecture.GEN11_ICL, iclG7.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, iclG7.driverBranch());
        assertTrue(iclG7.supportsPtbr());
        assertTrue(iclG7.isLegacyWindowsDriver());
        assertTrue(iclG7.isIntegratedWindowsUma());

        // Iris Plus 655 is Coffee Lake (Gen9.5), NOT Ice Lake (Gen11).
        assertEquals(Architecture.GEN9_5_LEGACY, irisPlus655.architecture());
        assertFalse(irisPlus655.supportsPtbr());
    }

    @Test
    void classifiesXeLpAndCoreUltraIntegratedFamilies() {
        var irisXe = IntelHardware.identify(
                "INTEL", "Intel(R) Iris(R) Xe Graphics", "Vulkan",
                "1.3.297 Intel Corporation Intel driver", "32.0.101.6314",
                DeviceType.INTEGRATED, true, 0x46A6, 0, new MemoryTopology(true, false));
        var uhd770 = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 770", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6559",
                DeviceType.INTEGRATED, true, 0xA780, 0, new MemoryTopology(true, false));
        var meteorLake = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6559",
                DeviceType.INTEGRATED, true, 0x7D55, 0, new MemoryTopology(true, false));
        var lunarLake = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) 140V GPU (16GB)", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6734",
                DeviceType.INTEGRATED, true, 0x64A0, 0, new MemoryTopology(true, false));

        assertEquals(Architecture.XE_LP_IGPU, irisXe.architecture());
        assertEquals(DriverBranch.WINDOWS_MODERN, irisXe.driverBranch());
        assertTrue(irisXe.isIntegratedWindowsUma());
        assertFalse(irisXe.isLegacyWindowsDriver());
        assertTrue(irisXe.supportsPtbr());
        assertFalse(irisXe.supportsVulkan(1, 4));

        assertEquals(Architecture.XE_LP_IGPU, uhd770.architecture());
        assertTrue(uhd770.supportsVulkan(1, 4));
        assertTrue(uhd770.isIntegratedWindowsUma());

        assertEquals(Architecture.XE_CORE_ULTRA_IGPU, meteorLake.architecture());
        assertTrue(meteorLake.isIntegratedWindowsUma());
        assertFalse(meteorLake.isDiscreteArc());
        assertTrue(meteorLake.supportsPtbr());

        assertEquals(Architecture.XE_CORE_ULTRA_IGPU, lunarLake.architecture());
        assertTrue(lunarLake.isIntegratedWindowsUma());
        assertFalse(lunarLake.isDiscreteArc());
        assertTrue(lunarLake.supportsVulkan(1, 4));
    }

    @Test
    void distinguishesArcIntegratedFromDiscreteAndNeverTreatsRebarArcAsUma() {
        var integrated = IntelHardware.identify("Intel", "Intel(R) Arc(TM) B390 Graphics", "Vulkan", "Mesa", DeviceType.OTHER, true);
        var discrete = IntelHardware.identify("0x8086", "Intel Arc B580", "Vulkan", "Mesa", DeviceType.DISCRETE, true);
        // Discrete Arc with Resizable BAR exposes DEVICE_LOCAL | HOST_VISIBLE, yet MUST remain discrete VRAM, NOT UMA.
        var rebarArcA770 = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) A770 Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6734",
                DeviceType.DISCRETE, true, 0x56A0, 0, new MemoryTopology(true, false));
        var arcProB50 = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) Pro B50 Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6734",
                DeviceType.OTHER, true, 0xE211, 0, new MemoryTopology(true, true));
        var dg1Max = IntelHardware.identify(
                "INTEL", "Intel(R) Iris(R) Xe MAX Graphics", "Vulkan",
                "1.3.297 Intel Corporation Intel driver", DeviceType.OTHER, true);

        assertTrue(integrated.intel() && integrated.integrated());
        assertEquals(Architecture.XE_CORE_ULTRA_IGPU, integrated.architecture());
        assertEquals(DriverBranch.MESA_ANV, integrated.driverBranch());
        assertTrue(integrated.isIntegratedUma());
        assertFalse(integrated.isIntegratedWindowsUma());
        assertFalse(integrated.isDiscreteArc());

        assertTrue(discrete.intel() && discrete.intelVulkan());
        assertFalse(discrete.integrated());
        assertEquals(Architecture.ARC_DISCRETE, discrete.architecture());
        assertEquals(DriverBranch.MESA_ANV, discrete.driverBranch());
        assertTrue(discrete.isDiscreteArc());
        assertTrue(discrete.discreteVram());
        assertFalse(discrete.unifiedMemory());
        assertFalse(discrete.isIntegratedUma());
        assertFalse(discrete.isIntegratedWindowsUma());

        assertEquals(Architecture.ARC_DISCRETE, rebarArcA770.architecture());
        assertEquals(DriverBranch.WINDOWS_MODERN, rebarArcA770.driverBranch());
        assertTrue(rebarArcA770.isDiscreteArc());
        assertTrue(rebarArcA770.discreteVram());
        assertFalse(rebarArcA770.unifiedMemory());
        assertFalse(rebarArcA770.integrated());
        assertFalse(rebarArcA770.isIntegratedUma());
        assertFalse(rebarArcA770.isIntegratedWindowsUma());
        assertFalse(rebarArcA770.isLegacyWindowsDriver());

        assertEquals(Architecture.ARC_DISCRETE, arcProB50.architecture());
        assertTrue(arcProB50.isDiscreteArc());
        assertFalse(arcProB50.isIntegratedUma());

        assertEquals(Architecture.ARC_DISCRETE, dg1Max.architecture());
        assertTrue(dg1Max.isDiscreteArc());
        assertFalse(dg1Max.isIntegratedUma());
    }

    @Test
    void disambiguatesGenericUhdNameByPciIdOrExplicitWddmBranch() {
        var cometLakeByPci = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", null,
                DeviceType.INTEGRATED, true, 0x9BC4, 0, new MemoryTopology(true, false));
        var cometLakeByWddm = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", "31.0.101.2130",
                DeviceType.INTEGRATED, true, 0, 0, null);
        var alderLakeByWddm = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6559",
                DeviceType.INTEGRATED, true, 0, 0, null);
        var ambiguous = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", null,
                DeviceType.INTEGRATED, true, 0, 0, null);

        assertEquals(Architecture.GEN9_5_LEGACY, cometLakeByPci.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, cometLakeByPci.driverBranch());

        assertEquals(Architecture.GEN9_5_LEGACY, cometLakeByWddm.architecture());
        assertEquals(DriverBranch.WINDOWS_LEGACY_21XX, cometLakeByWddm.driverBranch());

        assertEquals(Architecture.XE_LP_IGPU, alderLakeByWddm.architecture());
        assertEquals(DriverBranch.WINDOWS_MODERN, alderLakeByWddm.driverBranch());

        assertEquals(Architecture.UNKNOWN, ambiguous.architecture());
        assertTrue(ambiguous.isIntegratedUma());
    }

    @Test
    void parsesVulkanVersionWithoutConfusingWindowsFourPartDriverVersion() {
        assertEquals(new VulkanVersion(1, 3, 215), VulkanVersion.parseFromDriverInfo("1.3.215 Intel Corporation Intel driver"));
        assertEquals(new VulkanVersion(1, 4, 303), VulkanVersion.parseFromDriverInfo("1.4.303 Intel open-source Mesa driver"));
        assertEquals(VulkanVersion.UNKNOWN, VulkanVersion.parseFromDriverInfo("31.0.101.2141"));
        assertEquals(VulkanVersion.UNKNOWN, VulkanVersion.parseFromDriverInfo("1.0.101.2141"));
        assertEquals(new VulkanVersion(1, 3, 215), VulkanVersion.fromPackedApiVersion((1 << 22) | (3 << 12) | 215));
    }

    @Test
    void isolatesOtherVendorsAndSoftwareDevices() {
        var nvidia = IntelHardware.identify("NVIDIA Corporation", "GeForce Laptop", "OpenGL", "600", DeviceType.DISCRETE, true);
        var software = IntelHardware.identify("Intel", "Software renderer", "Vulkan", "1.3", DeviceType.CPU, true);
        var unknownBackend = IntelHardware.identify("Intel", "UHD 620", "Other", "x", DeviceType.INTEGRATED, true);
        assertFalse(nvidia.intel());
        assertEquals(Architecture.UNKNOWN, nvidia.architecture());
        assertFalse(nvidia.isIntegratedUma());
        assertFalse(nvidia.isDiscreteArc());

        assertFalse(software.intel());
        assertEquals(Architecture.UNKNOWN, software.architecture());

        assertTrue(unknownBackend.intel());
        assertFalse(unknownBackend.intelVulkan());
        assertFalse(unknownBackend.isIntegratedUma());
        assertFalse(unknownBackend.isLegacyWindowsDriver());
    }
}
