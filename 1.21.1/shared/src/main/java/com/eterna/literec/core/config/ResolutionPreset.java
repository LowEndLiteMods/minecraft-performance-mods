package com.eterna.literec.core.config;

public enum ResolutionPreset {
    P144("144p", 256, 144),
    P240("240p", 426, 240),
    P360("360p", 640, 360),
    P480("480p (420p)", 854, 480),
    P720("720p HD", 1280, 720),
    P1080("1080p FullHD", 1920, 1080),
    P1440("1440p 2K", 2560, 1440),
    P2160("2160p 4K", 3840, 2160);

    public final String label;
    public final int width;
    public final int height;

    ResolutionPreset(String label, int width, int height) {
        this.label = label;
        this.width = width;
        this.height = height;
    }

    public boolean exceedsMonitor(int monitorMaxWidth, int monitorMaxHeight) {
        if (monitorMaxWidth <= 0 || monitorMaxHeight <= 0) {
            return false;
        }
        return this.width > monitorMaxWidth || this.height > monitorMaxHeight;
    }

    public static ResolutionPreset maxSupportedForMonitor(int monitorMaxWidth, int monitorMaxHeight) {
        if (monitorMaxWidth <= 0 || monitorMaxHeight <= 0) {
            return P1080;
        }
        ResolutionPreset best = P144;
        for (ResolutionPreset preset : values()) {
            if (preset.width > monitorMaxWidth || preset.height > monitorMaxHeight) {
                continue;
            }
            best = preset;
        }
        return best;
    }

    public ResolutionPreset clampToMonitor(int monitorMaxWidth, int monitorMaxHeight) {
        if (!this.exceedsMonitor(monitorMaxWidth, monitorMaxHeight)) {
            return this;
        }
        return maxSupportedForMonitor(monitorMaxWidth, monitorMaxHeight);
    }

    public ResolutionPreset next() {
        ResolutionPreset[] all = values();
        return all[(this.ordinal() + 1) % all.length];
    }
}
