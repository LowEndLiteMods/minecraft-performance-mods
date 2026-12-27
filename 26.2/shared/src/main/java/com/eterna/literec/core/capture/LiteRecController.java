package com.eterna.literec.core.capture;

import com.eterna.literec.api.PlatformBridge;
import com.eterna.literec.core.config.EncoderType;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.config.ResolutionPreset;
import com.eterna.literec.core.ffmpeg.FFmpegDownloader;
import com.eterna.literec.core.ffmpeg.VideoEncoderProcess;
import com.eterna.literec.core.memory.OffHeapFramePool;
import com.eterna.literec.core.system.HardwareAnalyzer;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;

public class LiteRecController {
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final PlatformBridge bridge;
    private final LiteRecConfig config;
    private final Path configFilePath;
    private final FFmpegDownloader ffmpegDownloader;
    private volatile RecordingState state = RecordingState.IDLE;
    private OffHeapFramePool activePool;
    private VideoEncoderProcess activeEncoder;
    private long activeStartTimeNs;
    private long accumulatedActiveNs;
    private long videoEpochNs;
    private long lastGameFrameNs;
    private long lastQueuedIndex;
    private long lastPictureIndex;
    private long longestGapFrames;
    private long longestStallNs;
    private long audioBytes;
    private final byte[] silence = new byte[19200];
    private static final long AUDIO_BYTES_PER_MS = 192L; // 48 kHz, stereo, 16 bit
    private long capturedPictures;
    private long encoderBehind;
    private int effectiveFps;
    private ResolutionPreset activePreset = ResolutionPreset.P720;
    private final byte[] audioScratch = new byte[38400];
    private ResolutionPreset startupClampedFrom;
    private final AtomicBoolean pendingScreenshot = new AtomicBoolean(false);
    // Background start: the worker publishes its result here, the render thread picks it up.
    private volatile StartResult startResult;
    private volatile boolean cancelStart;
    private volatile Thread finalizeThread;

    // Cached duration string eliminates per-frame String.format allocations in HUD rendering.
    private long lastFormattedSec = -1L;
    private String cachedFormattedDuration = "00:00";
    private volatile String lastActiveEncoderLabel = "";
    private volatile boolean lastEncoderHardware = false;

    private static final class StartResult {
        private final VideoEncoderProcess encoder;
        private final OffHeapFramePool pool;
        StartResult(VideoEncoderProcess encoder, OffHeapFramePool pool) {
            this.encoder = encoder;
            this.pool = pool;
        }
        VideoEncoderProcess encoder() { return this.encoder; }
        OffHeapFramePool pool() { return this.pool; }
    }

    public LiteRecController(PlatformBridge bridge) {
        this.bridge = bridge;
        this.configFilePath = bridge.getConfigDir().resolve("literec").resolve("config.json");
        this.config = LiteRecConfig.load(this.configFilePath);
        this.ffmpegDownloader = new FFmpegDownloader(bridge.getConfigDir());
    }

    public void initializeOnClientReady() {
        int monW = this.bridge.getMonitorMaxWidth();
        int monH = this.bridge.getMonitorMaxHeight();
        this.startupClampedFrom = this.config.enforceMonitorCapOnStartup(this.configFilePath, monW, monH);
        if (this.startupClampedFrom != null) {
            this.bridge.logInfo("LiteRec auto-clamped resolution from " + this.startupClampedFrom.label
                + " to " + this.config.resolution.label + " for monitor " + monW + "x" + monH);
        }
        this.ffmpegDownloader.ensureAvailableAsync(this.config.customFfmpegPath, this.config.autoDownloadFfmpeg);
    }

    public LiteRecConfig getConfig() {
        return this.config;
    }

    public void saveConfig() {
        this.config.save(this.configFilePath);
    }

    public FFmpegDownloader getFfmpegDownloader() {
        return this.ffmpegDownloader;
    }

    public RecordingState getState() {
        return this.state;
    }

    public int getEffectiveFps() {
        return this.effectiveFps;
    }

    public ResolutionPreset getActivePreset() {
        return this.activePreset;
    }

    public String getActiveEncoderLabel() {
        VideoEncoderProcess enc = this.activeEncoder;
        if (enc != null) {
            return enc.getActiveEncoderLabel();
        }
        return this.lastActiveEncoderLabel;
    }

    public boolean isUsingHardwareGpu() {
        VideoEncoderProcess enc = this.activeEncoder;
        if (enc != null) {
            return enc.isUsingHardwareGpu();
        }
        return this.lastEncoderHardware;
    }

    public ResolutionPreset consumeStartupClampedNotice() {
        ResolutionPreset val = this.startupClampedFrom;
        this.startupClampedFrom = null;
        return val;
    }

    public Path getVideosDir() {
        return this.bridge.getGameDir().resolve("LiteRec").resolve("videos");
    }

    public Path getScreenshotsDir() {
        return this.bridge.getGameDir().resolve("screenshots").resolve("literec");
    }

    public void toggleStartStop() {
        if (this.state == RecordingState.IDLE) {
            this.startRecording();
        } else {
            this.stopRecording();
        }
    }

    public void togglePause() {
        if (this.state == RecordingState.RECORDING) {
            this.accumulatedActiveNs += System.nanoTime() - this.activeStartTimeNs;
            this.state = RecordingState.PAUSED;
        } else if (this.state == RecordingState.PAUSED) {
            long now = System.nanoTime();
            this.activeStartTimeNs = now;
            this.bridge.discardPendingFrames();
            // Continue the video timeline right after the last picture.
            long next = this.lastQueuedIndex + 1L;
            this.videoEpochNs = now - next * (1_000_000_000L / Math.max(1, this.effectiveFps));
            this.lastQueuedIndex = next - 1L;
            this.lastGameFrameNs = now;
            this.state = RecordingState.RECORDING;
        }
    }

    public void startRecording() {
        if (this.state != RecordingState.IDLE) {
            return;
        }
        Path ffmpeg = this.ffmpegDownloader.getResolvedBinary();
        if (ffmpeg == null) {
            this.ffmpegDownloader.ensureAvailableAsync(this.config.customFfmpegPath, this.config.autoDownloadFfmpeg);
            if (this.ffmpegDownloader.getStatus() == FFmpegDownloader.Status.DOWNLOADING) {
                this.bridge.notifyError("FFmpeg downloading (" + this.ffmpegDownloader.getProgressPercent() + "%). Wait a moment.");
            } else {
                this.bridge.notifyError("FFmpeg not ready: " + this.ffmpegDownloader.getLastError());
            }
            return;
        }
        int monW = this.bridge.getMonitorMaxWidth();
        int monH = this.bridge.getMonitorMaxHeight();
        int fbW = Math.max(16, this.bridge.getFramebufferWidth());
        int fbH = Math.max(16, this.bridge.getFramebufferHeight());
        this.activePreset = this.config.resolution.clampToMonitor(monW, monH);
        int targetH = this.activePreset.height;
        if (targetH > fbH && fbH >= 240 && this.activePreset.height >= 720) {
            targetH = fbH;
        }
        targetH = Math.max(16, targetH & ~1);
        // Multiple of 4: required by the packed NV12 layout.
        int targetW = Math.max(16, (int) Math.round(targetH * ((double) fbW / fbH) + 0.5) & ~3);
        int width = targetW;
        int height = targetH;
        int fps = this.config.fpsTarget.resolveEffectiveFps(this.bridge.getCurrentClientFps());
        this.effectiveFps = fps;

        String gpuVendor = this.bridge.getGpuVendor();
        String gpuRenderer = this.bridge.getGpuRenderer();
        int crf = this.config.lightweightOptimization ? Math.max(this.config.crfQuality, 26) : this.config.crfQuality;
        Path output = this.getVideosDir().resolve("LiteRec_" + FILE_TIME.format(LocalDateTime.now()) + ".mp4");

        boolean nv12 = this.bridge.prepareCapture(width, height);
        int frameBytes = nv12 ? width * height * 3 / 2 : width * height * 4;
        VideoEncoderProcess encoder = new VideoEncoderProcess(
            ffmpeg,
            this.bridge.getConfigDir().resolve("literec"),
            output,
            width,
            height,
            fps,
            crf,
            this.config.encoderType,
            gpuVendor,
            gpuRenderer,
            this.config.preferHardwareGpu,
            this.config.recordGameAudio,
            nv12,
            this.bridge::notifyError
        );

        this.cancelStart = false;
        this.startResult = null;
        this.accumulatedActiveNs = 0L;
        this.lastFormattedSec = -1L;
        this.state = RecordingState.STARTING;
        int bufferMb = this.config.bufferMemoryMb;
        Thread t = new Thread(() -> {
            OffHeapFramePool pool = null;
            try {
                pool = new OffHeapFramePool(bufferMb, frameBytes);
                encoder.start(pool);
                this.startResult = new StartResult(encoder, pool);
                this.bridge.logInfo("LiteRec recording " + width + "x" + height + "@" + fps
                    + (nv12 ? " NV12 " : " BGRA ") + "using " + encoder.getActiveEncoderLabel());
            } catch (Throwable e) {
                this.bridge.logError("Failed to start LiteRec FFmpeg encoder", e);
                this.bridge.notifyError("Start failed: " + e.getMessage());
                if (pool != null) {
                    pool.close();
                }
                this.state = RecordingState.IDLE;
            }
        }, "LiteRec-Start");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    /** Render thread: switch STARTING -> RECORDING once the encoder is up. */
    private void completeStart() {
        StartResult result = this.startResult;
        if (result == null) {
            return;
        }
        this.startResult = null;
        if (this.cancelStart) {
            runInBackground(result.encoder()::abort, "LiteRec-Abort");
            this.state = RecordingState.IDLE;
            return;
        }
        this.activeEncoder = result.encoder();
        this.activePool = result.pool();
        this.lastActiveEncoderLabel = this.activeEncoder.getActiveEncoderLabel();
        this.lastEncoderHardware = this.activeEncoder.isUsingHardwareGpu();
        this.bridge.discardPendingFrames();
        long now = System.nanoTime();
        this.activeStartTimeNs = now;
        this.videoEpochNs = now;
        this.lastGameFrameNs = now;
        this.lastQueuedIndex = -1L;
        this.lastPictureIndex = 0L;
        this.longestGapFrames = 0L;
        this.longestStallNs = 0L;
        this.audioBytes = 0L;
        this.capturedPictures = 0L;
        this.encoderBehind = 0L;
        this.state = RecordingState.RECORDING;
    }

    private static Thread runInBackground(Runnable task, String name) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
        return t;
    }

    public void stopRecording() {
        if (this.state == RecordingState.STARTING) {
            this.cancelStart = true;
            return;
        }
        if (this.state != RecordingState.RECORDING && this.state != RecordingState.PAUSED) {
            return;
        }
        if (this.state == RecordingState.RECORDING) {
            this.accumulatedActiveNs += System.nanoTime() - this.activeStartTimeNs;
        }
        this.state = RecordingState.SAVING;
        long endIndex = this.accumulatedActiveNs * this.effectiveFps / 1_000_000_000L - 1L;
        if (this.activeEncoder != null) {
            this.activeEncoder.setEndIndex(endIndex);
        }
        double seconds = this.accumulatedActiveNs / 1e9;
        this.bridge.logInfo(String.format(java.util.Locale.ROOT,
            "LiteRec stats: %.1f s, %d pictures (%.1f per second, target %d), longest gap %d ms, longest game freeze %d ms, encoder behind %d times",
            seconds, this.capturedPictures, this.capturedPictures / Math.max(0.001, seconds),
            this.effectiveFps, this.longestGapFrames * 1000L / Math.max(1, this.effectiveFps),
            this.longestStallNs / 1_000_000L, this.encoderBehind));
        VideoEncoderProcess encoderToFinish = this.activeEncoder;
        this.activeEncoder = null;
        this.activePool = null;
        this.finalizeThread = runInBackground(() -> {
            Path finished = encoderToFinish != null ? encoderToFinish.finish() : null;
            this.state = RecordingState.IDLE;
            if (finished != null && Files.exists(finished)) {
                this.bridge.notifyFileSaved(finished, true);
            }
        }, "LiteRec-Finalize");
    }

    /** Game is closing: wait so the current video is not lost. */
    public void shutdown() {
        this.cancelStart = true;
        stopRecording();
        Thread t = this.finalizeThread;
        if (t != null) {
            try {
                t.join(60_000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void takeScreenshot() {
        this.pendingScreenshot.set(true);
    }

    public void onFrameEnd() {
        if (this.pendingScreenshot.compareAndSet(true, false)) {
            int fbW = Math.max(16, this.bridge.getFramebufferWidth());
            int fbH = Math.max(16, this.bridge.getFramebufferHeight());
            ResolutionPreset effective = this.config.resolution.clampToMonitor(
                this.bridge.getMonitorMaxWidth(),
                this.bridge.getMonitorMaxHeight()
            );
            int shotH = effective.height;
            double fbAspect = (double) fbW / (double) fbH;
            int shotW = Math.max(16, (int) Math.round((double) shotH * fbAspect) + 1 & 0xFFFFFFFE);
            String name = "LiteShot_" + FILE_TIME.format(LocalDateTime.now()) + ".png";
            Path output = this.getScreenshotsDir().resolve(name);
            this.bridge.captureScreenshotNow(
                shotW,
                shotH & 0xFFFFFFFE,
                output,
                () -> this.bridge.notifyFileSaved(output, false),
                this.bridge::notifyError
            );
        }

        if (this.state == RecordingState.STARTING) {
            completeStart();
            return;
        }
        if (this.state != RecordingState.RECORDING || this.activePool == null || this.activeEncoder == null) {
            return;
        }
        if (!this.activeEncoder.isEncoderAlive()) {
            this.stopRecording();
            return;
        }
        long now = System.nanoTime();
        if (this.config.recordGameAudio) {
            captureAudio(now);
        }
        captureVideo(now);
    }

    /**
     * Every picture is tagged with the video frame index of the moment it was rendered and is encoded exactly once.
     * A slow GPU or encoder therefore means fewer pictures per second, never a growing backlog.
     */
    private void captureVideo(long now) {
        long interval = 1_000_000_000L / Math.max(1, this.effectiveFps);
        long stall = now - this.lastGameFrameNs;
        long gameDelta = Math.min(stall, interval);
        this.lastGameFrameNs = now;
        this.longestStallNs = Math.max(this.longestStallNs, stall);

        // 1) pick up finished readbacks
        while (true) {
            OffHeapFramePool.FrameSlot slot = this.activePool.acquireFreeSlot();
            if (slot == null) {
                this.encoderBehind++;
                break;
            }
            long index = this.bridge.collectFrame(slot.buffer);
            if (index < 0L) {
                this.activePool.releaseSlot(slot);
                break;
            }
            slot.index = index;
            this.longestGapFrames = Math.max(this.longestGapFrames, index - this.lastPictureIndex);
            this.lastPictureIndex = index;
            this.capturedPictures++;
            this.activePool.submitFilledSlot(slot);
        }

        // 2) request the current picture. When the encoder falls behind, ask less often: the motion stays even.
        int queued = this.activePool.getQueuedFrames();
        int limit = this.activePool.getMaxSlotCount();
        int step = queued > limit / 2 ? 3 : queued > limit / 5 ? 2 : 1;
        long index = (now - this.videoEpochNs + gameDelta / 2L) / interval;
        if (index >= this.lastQueuedIndex + step && this.bridge.queueFrame(index)) {
            this.lastQueuedIndex = index;
        }
    }

    /**
     * Minecraft produces sound per client tick and skips ticks after a freeze, while video follows the clock.
     * Fill such holes with silence so the two do not drift apart.
     */
    private void captureAudio(long now) {
        int bytes = this.bridge.drainAudioPcm(this.audioScratch);
        long elapsed = this.accumulatedActiveNs + now - this.activeStartTimeNs;
        long expected = elapsed / 1_000_000L * AUDIO_BYTES_PER_MS;
        long missing = expected - this.audioBytes - bytes;
        if (missing > 300L * AUDIO_BYTES_PER_MS) {
            long fill = (missing - 100L * AUDIO_BYTES_PER_MS) & ~3L;
            this.audioBytes += fill;
            while (fill > 0L) {
                int n = (int) Math.min(fill, this.silence.length);
                this.activeEncoder.writeAudioPcm(this.silence, n);
                fill -= n;
            }
        }
        if (bytes > 0) {
            this.activeEncoder.writeAudioPcm(this.audioScratch, bytes);
            this.audioBytes += bytes;
        }
    }

    public String getFormattedDuration() {
        long ns = this.accumulatedActiveNs;
        if (this.state == RecordingState.RECORDING) {
            ns += System.nanoTime() - this.activeStartTimeNs;
        }
        long sec = Math.max(0L, ns / 1000000000L);
        if (sec != this.lastFormattedSec) {
            this.lastFormattedSec = sec;
            long mins = sec / 60L;
            long remSec = sec % 60L;
            this.cachedFormattedDuration = (mins < 10 ? "0" : "") + mins + ":" + (remSec < 10 ? "0" : "") + remSec;
        }
        return this.cachedFormattedDuration;
    }

    public enum RecordingState {
        IDLE,
        STARTING,
        RECORDING,
        PAUSED,
        SAVING
    }
}
