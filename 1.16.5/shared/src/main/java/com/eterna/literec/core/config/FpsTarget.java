package com.eterna.literec.core.config;

public enum FpsTarget {
    AUTO(0, "Auto"),
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS"),
    FPS_120(120, "120 FPS"),
    FPS_144(144, "144 FPS"),
    FPS_240(240, "240 FPS");

    public final int fps;
    public final String label;

    FpsTarget(int fps, String label) {
        this.fps = fps;
        this.label = label;
    }

    public int resolveEffectiveFps(int currentClientFps) {
        if (this != AUTO) {
            return this.fps;
        }
        return currentClientFps >= 48 ? 60 : 30;
    }

    public FpsTarget next() {
        FpsTarget[] all = values();
        return all[(this.ordinal() + 1) % all.length];
    }
}
