package com.eterna.literec.core.system;

import com.eterna.literec.core.config.EncoderType;
import com.eterna.literec.core.config.FpsTarget;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.config.ResolutionPreset;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class HardwareAnalyzer {
    private HardwareAnalyzer() {
    }

    public static SystemProfile inspect(String gpuVendor, String gpuRenderer, int monitorWidth, int monitorHeight) {
        int mcRamMb = getAllocatedMinecraftRamMb();
        long osRamGb = detectOsRamGb();
        int cpuThreads = Math.max(2, Runtime.getRuntime().availableProcessors());
        EncoderType encoder = detectBestEncoder(gpuVendor, gpuRenderer);
        boolean integrated = isIntegratedOrLowEndGpu(gpuVendor, gpuRenderer);
        boolean dedicatedGpu = (encoder == EncoderType.NVENC || encoder == EncoderType.AMF) && !integrated;
        ResolutionPreset maxCap = ResolutionPreset.maxSupportedForMonitor(monitorWidth, monitorHeight);

        ResolutionPreset recRes;
        FpsTarget recFps;
        int recBufferMb;

        if (dedicatedGpu && osRamGb >= 16L && mcRamMb >= 3072 && cpuThreads >= 8) {
            recRes = maxCap.ordinal() > ResolutionPreset.P1080.ordinal() ? ResolutionPreset.P1440 : maxCap;
            recFps = FpsTarget.FPS_60;
            recBufferMb = 128;
        } else if (dedicatedGpu && osRamGb >= 8L && cpuThreads >= 4) {
            recRes = maxCap.ordinal() > ResolutionPreset.P1080.ordinal() ? ResolutionPreset.P1080 : maxCap;
            recFps = FpsTarget.FPS_60;
            recBufferMb = 96;
        } else if (encoder.isHardware() && osRamGb >= 8L && cpuThreads >= 4) {
            recRes = maxCap.ordinal() > ResolutionPreset.P720.ordinal() ? ResolutionPreset.P720 : maxCap;
            recFps = FpsTarget.FPS_30;
            recBufferMb = 64;
        } else if (osRamGb >= 6L && cpuThreads >= 4) {
            recRes = maxCap.ordinal() > ResolutionPreset.P720.ordinal() ? ResolutionPreset.P720 : maxCap;
            recFps = FpsTarget.FPS_30;
            recBufferMb = 48;
        } else {
            recRes = maxCap.ordinal() > ResolutionPreset.P480.ordinal() ? ResolutionPreset.P480 : maxCap;
            recFps = FpsTarget.FPS_30;
            recBufferMb = 32;
        }

        return new SystemProfile(
            mcRamMb,
            osRamGb,
            cpuThreads,
            gpuVendor == null ? "Unknown" : gpuVendor,
            gpuRenderer == null ? "Unknown GPU" : gpuRenderer,
            monitorWidth,
            monitorHeight,
            encoder,
            recRes,
            recFps,
            recBufferMb
        );
    }

    public static SystemProfile applyAutoSettings(LiteRecConfig config, String gpuVendor, String gpuRenderer, int monitorWidth, int monitorHeight) {
        SystemProfile profile = inspect(gpuVendor, gpuRenderer, monitorWidth, monitorHeight);
        config.encoderType = EncoderType.AUTO;
        config.preferHardwareGpu = true;
        config.resolution = profile.recommendedResolution();
        config.fpsTarget = profile.recommendedFps();
        config.bufferMemoryMb = profile.recommendedBufferMb();
        config.lightweightOptimization = true;
        return profile;
    }

    public static EncoderType detectBestEncoder(String gpuVendor, String gpuRenderer) {
        List<EncoderType> order = buildHardwareProbeOrder(gpuVendor, gpuRenderer);
        return order.isEmpty() ? EncoderType.CPU_X264 : order.get(0);
    }

    /**
     * Builds an ordered list of ALL compatible hardware GPU encoders for the current OS and GPU,
     * including integrated laptop GPUs (Intel UHD/HD/Iris, AMD Vega/RDNA APU, Windows MediaFoundation, Linux VAAPI).
     * CPU libx264 is intentionally NOT included here so callers always exhaust GPU options first.
     */
    public static List<EncoderType> buildHardwareProbeOrder(String gpuVendor, String gpuRenderer) {
        return buildHardwareProbeOrderForOs(gpuVendor, gpuRenderer, System.getProperty("os.name", ""));
    }

    public static List<EncoderType> buildHardwareProbeOrderForOs(String gpuVendor, String gpuRenderer, String osName) {
        String os = (osName == null ? "" : osName).toLowerCase(Locale.ROOT);
        String combined = ((gpuVendor == null ? "" : gpuVendor) + " " + (gpuRenderer == null ? "" : gpuRenderer)).toLowerCase(Locale.ROOT);
        boolean isWin = os.contains("win");
        boolean isMac = os.contains("mac") || os.contains("darwin");
        boolean isLinux = !isWin && !isMac;

        List<EncoderType> order = new ArrayList<>(5);
        if (isSoftwareRenderer(combined)) {
            return order;
        }

        if (isMac) {
            order.add(EncoderType.VIDEOTOOLBOX);
            return order;
        }

        boolean isNvidia = combined.contains("nvidia") || combined.contains("geforce")
            || combined.contains("rtx") || combined.contains("gtx") || combined.contains("quadro");
        boolean isAmd = combined.contains("amd") || combined.contains("radeon")
            || combined.contains("vega") || combined.contains("ryzen") || combined.contains("ati ");
        boolean isIntel = combined.contains("intel") || combined.contains("uhd")
            || combined.contains("hd graphics") || combined.contains("iris") || combined.contains("arc ");

        if (isWin) {
            if (isNvidia) {
                addUnique(order, EncoderType.NVENC);
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.AMF);
                addUnique(order, EncoderType.MF);
            } else if (isAmd) {
                addUnique(order, EncoderType.AMF);
                addUnique(order, EncoderType.MF);
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.NVENC);
            } else if (isIntel) {
                // Includes Intel UHD 600/610/620/630, HD 4000-5500, Iris Xe, Arc.
                // Never ban integrated Intel GPUs — QSV low-power or MediaFoundation offloads encoding off the CPU!
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.MF);
                addUnique(order, EncoderType.NVENC);
                addUnique(order, EncoderType.AMF);
            } else {
                addUnique(order, EncoderType.MF);
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.AMF);
                addUnique(order, EncoderType.NVENC);
            }
        } else if (isLinux) {
            if (isNvidia) {
                addUnique(order, EncoderType.NVENC);
                addUnique(order, EncoderType.VAAPI);
                addUnique(order, EncoderType.QSV);
            } else if (isIntel) {
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.VAAPI);
                addUnique(order, EncoderType.NVENC);
            } else if (isAmd) {
                addUnique(order, EncoderType.VAAPI);
                addUnique(order, EncoderType.AMF);
                addUnique(order, EncoderType.NVENC);
                addUnique(order, EncoderType.QSV);
            } else {
                addUnique(order, EncoderType.VAAPI);
                addUnique(order, EncoderType.QSV);
                addUnique(order, EncoderType.NVENC);
            }
        }
        return order;
    }

    public static boolean isIntegratedOrLowEndGpu(String gpuVendor, String gpuRenderer) {
        String combined = ((gpuVendor == null ? "" : gpuVendor) + " " + (gpuRenderer == null ? "" : gpuRenderer)).toLowerCase(Locale.ROOT);
        return combined.contains("uhd")
            || combined.contains("hd graphics")
            || combined.contains("iris")
            || combined.contains("intel") && !combined.contains("arc ")
            || combined.contains("vega")
            || combined.contains("radeon(tm) graphics")
            || combined.contains("radeon graphics")
            || combined.contains("mx1")
            || combined.contains("mx2")
            || combined.contains("mx3")
            || combined.contains("mx4")
            || combined.contains("gt 7")
            || combined.contains("gt 1030");
    }

    public static boolean isSoftwareRenderer(String combinedLower) {
        if (combinedLower == null || combinedLower.isEmpty()) {
            return false;
        }
        return combinedLower.contains("llvmpipe")
            || combinedLower.contains("softpipe")
            || combinedLower.contains("swiftshader")
            || combinedLower.contains("microsoft basic render");
    }

    private static void addUnique(List<EncoderType> list, EncoderType type) {
        if (!list.contains(type)) {
            list.add(type);
        }
    }

    public static int getAllocatedMinecraftRamMb() {
        return (int) Math.max(512L, Runtime.getRuntime().maxMemory() / 1048576L);
    }

    public static long getSystemPhysicalRamGb() {
        return detectOsRamGb();
    }

    private static long detectOsRamGb() {
        try {
            OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            Method m = Class.forName("com.sun.management.OperatingSystemMXBean").getMethod("getTotalMemorySize");
            Object res = m.invoke(bean);
            if (res instanceof Long) {
                long bytes = ((Long) res).longValue();
                if (bytes > 0L) {
                    return Math.max(4L, Math.round((double) bytes / 1.073741824E9));
                }
            }
        } catch (Throwable ignored) {
        }
        return 8L;
    }

    public static final class SystemProfile {
        private final int mcAllocatedRamMb;
        private final long osTotalRamGb;
        private final int cpuThreads;
        private final String gpuVendor;
        private final String gpuRenderer;
        private final int monitorWidth;
        private final int monitorHeight;
        private final EncoderType recommendedEncoder;
        private final ResolutionPreset recommendedResolution;
        private final FpsTarget recommendedFps;
        private final int recommendedBufferMb;

        public SystemProfile(
            int mcAllocatedRamMb,
            long osTotalRamGb,
            int cpuThreads,
            String gpuVendor,
            String gpuRenderer,
            int monitorWidth,
            int monitorHeight,
            EncoderType recommendedEncoder,
            ResolutionPreset recommendedResolution,
            FpsTarget recommendedFps,
            int recommendedBufferMb
        ) {
            this.mcAllocatedRamMb = mcAllocatedRamMb;
            this.osTotalRamGb = osTotalRamGb;
            this.cpuThreads = cpuThreads;
            this.gpuVendor = gpuVendor;
            this.gpuRenderer = gpuRenderer;
            this.monitorWidth = monitorWidth;
            this.monitorHeight = monitorHeight;
            this.recommendedEncoder = recommendedEncoder;
            this.recommendedResolution = recommendedResolution;
            this.recommendedFps = recommendedFps;
            this.recommendedBufferMb = recommendedBufferMb;
        }

        public int mcAllocatedRamMb() {
            return this.mcAllocatedRamMb;
        }

        public long osTotalRamGb() {
            return this.osTotalRamGb;
        }

        public int cpuThreads() {
            return this.cpuThreads;
        }

        public String gpuVendor() {
            return this.gpuVendor;
        }

        public String gpuRenderer() {
            return this.gpuRenderer;
        }

        public int monitorWidth() {
            return this.monitorWidth;
        }

        public int monitorHeight() {
            return this.monitorHeight;
        }

        public EncoderType recommendedEncoder() {
            return this.recommendedEncoder;
        }

        public ResolutionPreset recommendedResolution() {
            return this.recommendedResolution;
        }

        public FpsTarget recommendedFps() {
            return this.recommendedFps;
        }

        public int recommendedBufferMb() {
            return this.recommendedBufferMb;
        }
    }
}
