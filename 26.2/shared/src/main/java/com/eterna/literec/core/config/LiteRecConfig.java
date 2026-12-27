package com.eterna.literec.core.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class LiteRecConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int[] MEMORY_PRESETS_MB = new int[]{
        32, 48, 64, 96, 128, 200, 300, 500, 750, 1024, 1536, 2048
    };

    public ResolutionPreset resolution = ResolutionPreset.P720;
    public FpsTarget fpsTarget = FpsTarget.AUTO;
    public EncoderType encoderType = EncoderType.AUTO;
    // Lazy pool cap: only allocates a handful of slots until needed, so 64 MB stays compact on laptops.
    public int bufferMemoryMb = 64;
    public int crfQuality = 24;
    public boolean recordGameAudio = true;
    public boolean captureCursorInMenus = true;
    public boolean lightweightOptimization = true;
    public boolean preferHardwareGpu = true;
    public boolean autoDownloadFfmpeg = true;
    public String customFfmpegPath = "";
    public boolean showRecordingHud = true;
    public int hudX = 12;
    public int hudY = 12;
    public int keyOpenSettings = 79;
    public int keyScreenshot = 298;
    public int keyStartStop = 299;
    public int keyPauseResume = 300;

    public ResolutionPreset enforceMonitorCapOnStartup(Path configPath, int monitorWidth, int monitorHeight) {
        if (this.resolution.exceedsMonitor(monitorWidth, monitorHeight)) {
            ResolutionPreset previous = this.resolution;
            this.resolution = this.resolution.clampToMonitor(monitorWidth, monitorHeight);
            this.save(configPath);
            return previous;
        }
        return null;
    }

    public int nextMemoryPresetMb() {
        for (int preset : MEMORY_PRESETS_MB) {
            if (preset <= this.bufferMemoryMb) {
                continue;
            }
            this.bufferMemoryMb = preset;
            return this.bufferMemoryMb;
        }
        this.bufferMemoryMb = MEMORY_PRESETS_MB[0];
        return this.bufferMemoryMb;
    }

    public static LiteRecConfig load(Path path) {
        if (Files.exists(path)) {
            try (BufferedReader reader = Files.newBufferedReader(path)) {
                LiteRecConfig loaded = GSON.fromJson(reader, LiteRecConfig.class);
                if (loaded != null) {
                    return loaded.sanitize();
                }
            } catch (Exception ignored) {
            }
        }
        LiteRecConfig defaults = new LiteRecConfig();
        defaults.save(path);
        return defaults;
    }

    public void save(Path path) {
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            try (BufferedWriter writer = Files.newBufferedWriter(path)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException ignored) {
        }
    }

    public LiteRecConfig sanitize() {
        if (this.resolution == null) {
            this.resolution = ResolutionPreset.P1080;
        }
        if (this.fpsTarget == null) {
            this.fpsTarget = FpsTarget.AUTO;
        }
        if (this.encoderType == null) {
            this.encoderType = EncoderType.AUTO;
        }
        if (this.bufferMemoryMb < 32) {
            this.bufferMemoryMb = 32;
        }
        if (this.bufferMemoryMb > 2048) {
            this.bufferMemoryMb = 2048;
        }
        if (this.crfQuality < 14 || this.crfQuality > 35) {
            this.crfQuality = 24;
        }
        if (this.customFfmpegPath == null) {
            this.customFfmpegPath = "";
        }
        if (this.hudX < 0) {
            this.hudX = 12;
        }
        if (this.hudY < 0) {
            this.hudY = 12;
        }
        return this;
    }
}
