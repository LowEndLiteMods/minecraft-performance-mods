package com.eterna.literec.core.ffmpeg;

import com.eterna.literec.core.config.EncoderType;
import com.eterna.literec.core.memory.OffHeapFramePool;
import com.eterna.literec.core.system.HardwareAnalyzer;
import com.sun.jna.Function;
import com.sun.jna.Pointer;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class VideoEncoderProcess {
    // 128 KB direct pipe scratch buffer replaces the original 4.25 MB (BufferedOutputStream 4MB + 256KB) heap overhead.
    private static final int WRITE_SCRATCH_BYTES = 131072;
    private static final int AUDIO_BUF_BYTES = 32768;

    private static final ConcurrentHashMap<String, EncoderProfile> PROBE_CACHE = new ConcurrentHashMap<>();

    private final Path ffmpegBinary;
    private final Path logFile;
    private final Path finalOutputFile;
    private final Path tempVideoFile;
    private final Path tempAudioFile;
    private final int width;
    private final int height;
    private final int fps;
    private final int crf;
    private final EncoderType requestedEncoder;
    private final String gpuVendor;
    private final String gpuRenderer;
    private final boolean preferHardwareGpu;
    private final boolean recordAudio;
    private final boolean nv12Input;
    private final ConcurrentLinkedQueue<byte[]> audioQueue = new ConcurrentLinkedQueue<>();
    private volatile OffHeapFramePool framePool;
    private boolean boosted;
    private volatile long endIndex;
    private final Consumer<String> onFatalError;

    private volatile EncoderProfile activeProfile;
    private Process process;
    private OutputStream videoOut;
    private final byte[] writeScratch = new byte[WRITE_SCRATCH_BYTES];
    private OutputStream audioFileOut;
    private long audioBytesWritten = 0L;
    private Thread writerThread;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean failed = new AtomicBoolean(false);

    public VideoEncoderProcess(
        Path ffmpegBinary,
        Path logDir,
        Path outputFile,
        int width,
        int height,
        int fps,
        int crf,
        EncoderType encoderType,
        String gpuVendor,
        String gpuRenderer,
        boolean preferHardwareGpu,
        boolean recordAudio,
        boolean nv12Input,
        Consumer<String> onFatalError
    ) {
        this.ffmpegBinary = ffmpegBinary;
        this.logFile = logDir.resolve("ffmpeg-last.log");
        this.finalOutputFile = outputFile;
        String baseName = outputFile.getFileName().toString().replace(".mp4", "");
        this.tempVideoFile = outputFile.getParent().resolve("." + baseName + ".video.tmp.mp4");
        this.tempAudioFile = outputFile.getParent().resolve("." + baseName + ".audio.tmp.pcm");
        this.width = width & 0xFFFFFFFE;
        this.height = height & 0xFFFFFFFE;
        this.fps = Math.max(1, fps);
        this.crf = crf;
        this.requestedEncoder = encoderType == null ? EncoderType.AUTO : encoderType;
        this.gpuVendor = gpuVendor == null ? "" : gpuVendor;
        this.gpuRenderer = gpuRenderer == null ? "" : gpuRenderer;
        this.preferHardwareGpu = preferHardwareGpu;
        this.recordAudio = recordAudio;
        this.nv12Input = nv12Input;
        this.onFatalError = onFatalError;
    }

    /** Blocking (probes FFmpeg). Never call on the render thread. */
    public void start(OffHeapFramePool pool) throws IOException {
        this.framePool = pool;
        Files.createDirectories(this.finalOutputFile.getParent());
        Files.createDirectories(this.logFile.getParent());

        String cacheKey = buildCacheKey();
        List<EncoderProfile> candidates = buildCandidateProfiles();

        EncoderProfile cached = PROBE_CACHE.get(cacheKey);
        if (cached == null) {
            cached = readDiskCache(cacheKey, candidates);
        }
        EncoderProfile selected = null;

        if (cached != null) {
            selected = cached;
            if (!tryLaunch(selected)) {
                PROBE_CACHE.remove(cacheKey);
                selected = null;
            }
        }

        if (selected == null) {
            for (EncoderProfile candidate : candidates) {
                if (candidate.type != EncoderType.CPU_X264 && !probeProfile(candidate)) {
                    continue;
                }
                if (tryLaunch(candidate)) {
                    selected = candidate;
                    PROBE_CACHE.put(cacheKey, candidate);
                    writeDiskCache(cacheKey, candidate);
                    break;
                }
            }
        }

        if (selected == null) {
            EncoderProfile fallback = new EncoderProfile(EncoderType.CPU_X264, ProfileVariant.DEFAULT, null, "x264 (CPU)");
            if (!tryLaunch(fallback)) {
                throw new IOException("No working video encoder found. Check config/literec/ffmpeg-last.log");
            }
            selected = fallback;
        }

        this.activeProfile = selected;
        this.videoOut = this.process.getOutputStream();
        if (this.recordAudio) {
            this.audioFileOut = new BufferedOutputStream(Files.newOutputStream(this.tempAudioFile), AUDIO_BUF_BYTES);
        }
        this.running.set(true);
        this.writerThread = new Thread(this::writeLoop, "LiteRec-VideoWriter");
        this.writerThread.setDaemon(true);
        // Slightly below normal so the Minecraft render thread keeps priority on 2-4 core laptops.
        this.writerThread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        this.writerThread.start();
    }

    private boolean tryLaunch(EncoderProfile profile) {
        try {
            List<String> cmd = buildVideoCommand(profile);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(this.logFile.toFile());
            Process p = pb.start();
            lowerPriority(p);
            this.process = p;
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private String buildCacheKey() {
        long size = 0L;
        long mtime = 0L;
        try {
            size = Files.size(this.ffmpegBinary);
            mtime = Files.getLastModifiedTime(this.ffmpegBinary).toMillis();
        } catch (IOException ignored) {
        }
        return this.ffmpegBinary.toAbsolutePath() + "|" + size + "|" + mtime
            + "|" + this.gpuVendor + "|" + this.gpuRenderer
            + "|" + this.requestedEncoder.name() + "|" + this.preferHardwareGpu;
    }

    private List<EncoderProfile> buildCandidateProfiles() {
        List<EncoderProfile> list = new ArrayList<>();
        if (this.requestedEncoder == EncoderType.CPU_X264) {
            list.add(new EncoderProfile(EncoderType.CPU_X264, ProfileVariant.DEFAULT, null, "x264 (CPU)"));
            list.add(new EncoderProfile(EncoderType.CPU_X264, ProfileVariant.FALLBACK, null, "x264 basic (CPU)"));
            return list;
        }

        if (this.requestedEncoder != EncoderType.AUTO) {
            appendVariantsForEncoder(list, this.requestedEncoder);
        }

        if (this.requestedEncoder == EncoderType.AUTO || this.preferHardwareGpu) {
            List<EncoderType> hwOrder = HardwareAnalyzer.buildHardwareProbeOrder(this.gpuVendor, this.gpuRenderer);
            for (EncoderType hw : hwOrder) {
                if (hw == this.requestedEncoder) {
                    continue;
                }
                appendVariantsForEncoder(list, hw);
            }
        }

        // Absolute last resort: ultra-low-CPU libx264 tuning.
        list.add(new EncoderProfile(EncoderType.CPU_X264, ProfileVariant.DEFAULT, null, "x264 (CPU)"));
        list.add(new EncoderProfile(EncoderType.CPU_X264, ProfileVariant.FALLBACK, null, "x264 basic (CPU)"));
        return list;
    }

    private void appendVariantsForEncoder(List<EncoderProfile> list, EncoderType type) {
        switch (type) {
            case QSV:
                list.add(new EncoderProfile(EncoderType.QSV, ProfileVariant.LOW_POWER, null, "QSV Low-Power (GPU)"));
                list.add(new EncoderProfile(EncoderType.QSV, ProfileVariant.DEFAULT, null, "QSV (GPU)"));
                break;
            case NVENC:
                list.add(new EncoderProfile(EncoderType.NVENC, ProfileVariant.DEFAULT, null, "NVENC (GPU)"));
                list.add(new EncoderProfile(EncoderType.NVENC, ProfileVariant.FALLBACK, null, "NVENC compat (GPU)"));
                break;
            case AMF:
                list.add(new EncoderProfile(EncoderType.AMF, ProfileVariant.DEFAULT, null, "AMF (GPU)"));
                list.add(new EncoderProfile(EncoderType.AMF, ProfileVariant.FALLBACK, null, "AMF compat (GPU)"));
                break;
            case MF:
                list.add(new EncoderProfile(EncoderType.MF, ProfileVariant.DEFAULT, null, "MediaFoundation (GPU)"));
                list.add(new EncoderProfile(EncoderType.MF, ProfileVariant.FALLBACK, null, "MediaFoundation CBR (GPU)"));
                break;
            case VAAPI:
                for (String dev : findVaapiDevices()) {
                    list.add(new EncoderProfile(EncoderType.VAAPI, ProfileVariant.DEFAULT, dev, "VAAPI (GPU)"));
                }
                break;
            case VIDEOTOOLBOX:
                list.add(new EncoderProfile(EncoderType.VIDEOTOOLBOX, ProfileVariant.DEFAULT, null, "VideoToolbox (GPU)"));
                break;
            default:
                break;
        }
    }

    private static List<String> findVaapiDevices() {
        List<String> devs = new ArrayList<>(2);
        String[] candidates = {"/dev/dri/renderD128", "/dev/dri/renderD129"};
        for (String c : candidates) {
            if (Files.exists(Paths.get(c))) {
                devs.add(c);
            }
        }
        return devs;
    }

    private boolean probeProfile(EncoderProfile profile) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add(this.ffmpegBinary.toAbsolutePath().toString());
            cmd.add("-y");
            cmd.add("-hide_banner");
            cmd.add("-loglevel");
            cmd.add("error");
            if (profile.type == EncoderType.VAAPI && profile.device != null) {
                cmd.add("-vaapi_device");
                cmd.add(profile.device);
            }
            cmd.add("-f");
            cmd.add("lavfi");
            cmd.add("-i");
            // 640x360 avoids rejection by Intel/AMD hardware drivers that refuse tiny 256x256 surfaces.
            cmd.add("color=c=black:s=640x360:r=30:d=0.1");
            cmd.add("-frames:v");
            cmd.add("2");
            appendPixelFormatAndEncoderArgs(cmd, profile);
            cmd.add("-f");
            cmd.add("null");
            cmd.add("-");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true)
                .redirectOutput(nullRedirect()).start();
            lowerPriority(p);
            boolean finished = p.waitFor(5L, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private List<String> buildVideoCommand(EncoderProfile profile) {
        List<String> cmd = new ArrayList<>();
        cmd.add(this.ffmpegBinary.toAbsolutePath().toString());
        cmd.add("-y");
        cmd.add("-hide_banner");
        cmd.add("-loglevel");
        cmd.add("error");
        if (profile.type == EncoderType.VAAPI && profile.device != null) {
            cmd.add("-vaapi_device");
            cmd.add(profile.device);
        }
        // Size, pixel format and per-frame timestamps come from the Matroska stream.
        cmd.add("-f");
        cmd.add("matroska");
        cmd.add("-i");
        cmd.add("pipe:0");
        cmd.add("-an");
        appendPixelFormatAndEncoderArgs(cmd, profile);
        // Variable frame rate: encode each picture once, never fabricate duplicates.
        Collections.addAll(cmd, "-fps_mode", "passthrough", "-enc_time_base", "1:" + this.fps,
            "-video_track_timescale", "90000");
        if (this.nv12Input) {
            // Matches the conversion done by the capture shader.
            Collections.addAll(cmd, "-color_range", "tv", "-colorspace", "bt709",
                "-color_primaries", "bt709", "-color_trc", "bt709");
        }
        if (!this.recordAudio) {
            // With audio the mux step rewrites the file anyway.
            cmd.add("-movflags");
            cmd.add("+faststart");
        }
        cmd.add(this.tempVideoFile.toAbsolutePath().toString());
        return cmd;
    }

    private void appendPixelFormatAndEncoderArgs(List<String> cmd, EncoderProfile profile) {
        EncoderType type = profile.type;
        if (type == EncoderType.VAAPI) {
            cmd.add("-vf");
            cmd.add("format=nv12,hwupload");
            cmd.add("-c:v");
            cmd.add(type.ffmpegCodec);
            cmd.add("-qp");
            cmd.add(String.valueOf(this.crf));
            cmd.add("-bf");
            cmd.add("0");
            return;
        }

        // GPU encoders natively accept nv12 — avoids extra CPU planar conversion pass.
        cmd.add("-pix_fmt");
        cmd.add(this.nv12Input || type.isHardware() ? "nv12" : "yuv420p");
        cmd.add("-c:v");
        cmd.add(type.ffmpegCodec);

        switch (type) {
            case NVENC:
                cmd.add("-preset");
                cmd.add(profile.variant == ProfileVariant.DEFAULT ? "p1" : "fast");
                if (profile.variant == ProfileVariant.DEFAULT) {
                    cmd.add("-tune");
                    cmd.add("ll");
                    cmd.add("-spatial-aq");
                    cmd.add("0");
                    cmd.add("-temporal-aq");
                    cmd.add("0");
                }
                cmd.add("-rc");
                cmd.add("vbr");
                cmd.add("-cq");
                cmd.add(String.valueOf(this.crf));
                cmd.add("-bf");
                cmd.add("0");
                break;
            case QSV:
                cmd.add("-preset");
                cmd.add("veryfast");
                if (profile.variant == ProfileVariant.LOW_POWER) {
                    cmd.add("-low_power");
                    cmd.add("1");
                }
                cmd.add("-global_quality");
                cmd.add(String.valueOf(this.crf));
                cmd.add("-look_ahead");
                cmd.add("0");
                cmd.add("-async_depth");
                cmd.add("2");
                cmd.add("-bf");
                cmd.add("0");
                break;
            case AMF:
                if (profile.variant == ProfileVariant.DEFAULT) {
                    cmd.add("-usage");
                    cmd.add("ultralowlatency");
                    cmd.add("-quality");
                    cmd.add("speed");
                    cmd.add("-rc");
                    cmd.add("cqp");
                    cmd.add("-qp_i");
                    cmd.add(String.valueOf(this.crf));
                    cmd.add("-qp_p");
                    cmd.add(String.valueOf(this.crf));
                    cmd.add("-bf");
                    cmd.add("0");
                } else {
                    cmd.add("-quality");
                    cmd.add("speed");
                }
                break;
            case MF:
                cmd.add("-hw_encoding");
                cmd.add("1");
                if (profile.variant == ProfileVariant.DEFAULT) {
                    int mfQuality = Math.max(40, Math.min(90, 100 - this.crf * 2 + 16));
                    cmd.add("-rate_control");
                    cmd.add("quality");
                    cmd.add("-quality");
                    cmd.add(String.valueOf(mfQuality));
                } else {
                    cmd.add("-b:v");
                    cmd.add(estimateBitrateKbps() + "k");
                }
                break;
            case VIDEOTOOLBOX:
                cmd.add("-allow_sw");
                cmd.add("0");
                cmd.add("-realtime");
                cmd.add("1");
                int vtQuality = Math.max(35, Math.min(85, 100 - this.crf * 2 + 12));
                cmd.add("-q:v");
                cmd.add(String.valueOf(vtQuality));
                break;
            default: {
                int x264Threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 2));
                cmd.add("-preset");
                cmd.add("ultrafast");
                if (profile.variant == ProfileVariant.DEFAULT) {
                    cmd.add("-tune");
                    cmd.add("zerolatency");
                    cmd.add("-x264-params");
                    cmd.add("rc-lookahead=0:ref=1:bframes=0:scenecut=0:me=dia:subme=0:trellis=0:aq-mode=0:weightp=0:weightb=0:8x8dct=0");
                }
                cmd.add("-crf");
                cmd.add(String.valueOf(this.crf));
                cmd.add("-threads");
                cmd.add(String.valueOf(x264Threads));
                break;
            }
        }
    }

    private int estimateBitrateKbps() {
        long pixelsPerSec = (long) this.width * this.height * this.fps;
        double qualityFactor = Math.max(0.05, Math.min(0.22, 0.24 - (this.crf - 18) * 0.012));
        return (int) Math.max(1200L, Math.min(35000L, Math.round(pixelsPerSec * qualityFactor / 1000.0)));
    }

    public String getActiveEncoderLabel() {
        EncoderProfile p = this.activeProfile;
        return p == null ? this.requestedEncoder.shortLabel : p.label;
    }

    public boolean isUsingHardwareGpu() {
        EncoderProfile p = this.activeProfile;
        return p != null && p.type.isHardware();
    }

    public boolean isEncoderAlive() {
        return this.process != null && this.process.isAlive() && !this.failed.get();
    }

    /** Render thread: only queues; the disk write happens on the writer thread. */
    public void writeAudioPcm(byte[] pcm, int length) {
        if (this.audioFileOut != null && length > 0 && this.running.get()) {
            this.audioQueue.add(Arrays.copyOf(pcm, length));
        }
    }

    private void flushAudio() throws IOException {
        byte[] chunk;
        while ((chunk = this.audioQueue.poll()) != null) {
            this.audioFileOut.write(chunk);
            this.audioBytesWritten += chunk.length;
        }
    }

    /** The last picture stays until this video frame (keeps the duration right when stopping). */
    public void setEndIndex(long index) {
        this.endIndex = index;
    }

    private void writeLoop() {
        OffHeapFramePool.FrameSlot last = null;
        try {
            MkvPipeWriter mkv = new MkvPipeWriter(this.videoOut);
            mkv.writeHeader(this.width, this.height, this.fps, this.nv12Input);
            while ((this.running.get() || this.framePool.getQueuedFrames() > 0)
                && (this.process.isAlive() || this.framePool.getQueuedFrames() != 0)) {
                OffHeapFramePool.FrameSlot slot = this.framePool.pollFilledSlot(50L);
                // FFmpeg runs below the game; if frames pile up it is starving, so give it normal priority.
                if (!this.boosted && this.framePool.getQueuedFrames() > this.framePool.getMaxSlotCount() / 3) {
                    this.boosted = true;
                    setWindowsPriority(this.process, 0x20);
                }
                flushAudio();
                if (slot == null) {
                    continue;
                }
                // Keep the newest picture around: it may be needed once more at the very end.
                if (last != null) {
                    this.framePool.releaseSlot(last);
                }
                last = slot;
                mkv.writeFrame(slot.index, slot.buffer);
            }
            if (last != null && this.endIndex > last.index) {
                mkv.writeFrame(this.endIndex, last.buffer);
            }
            flushAudio();
            this.videoOut.flush();
        } catch (Exception e) {
            this.failed.set(true);
            if (this.onFatalError != null) {
                EncoderProfile p = this.activeProfile;
                String label = p == null ? "unknown" : p.type.ffmpegCodec;
                this.onFatalError.accept("FFmpeg pipe failed (" + label + "): " + e.getMessage());
            }
        } finally {
            if (last != null) {
                this.framePool.releaseSlot(last);
            }
        }
    }

    /** Keeps FFmpeg below the game so encoding never steals the frame time. */
    private static void lowerPriority(Process p) {
        if (isWindows()) {
            setWindowsPriority(p, 0x4000); // BELOW_NORMAL_PRIORITY_CLASS
            return;
        }
        long pid = getProcessPid(p);
        if (pid <= 0L) return;
        try {
            new ProcessBuilder("renice", "-n", "10", "-p", Long.toString(pid))
                .redirectErrorStream(true)
                .redirectOutput(nullRedirect())
                .start();
        } catch (Throwable ignored) {
            // Priority is an optimisation only.
        }
    }

    private static void setWindowsPriority(Process p, int priorityClass) {
        try {
            if (isWindows()) {
                long pid = getProcessPid(p);
                if (pid <= 0L) return;
                Function open = Function.getFunction("kernel32", "OpenProcess", Function.ALT_CONVENTION);
                Pointer handle = (Pointer) open.invoke(Pointer.class, new Object[]{0x0200, 0, (int) pid});
                if (handle != null) {
                    Function.getFunction("kernel32", "SetPriorityClass", Function.ALT_CONVENTION)
                        .invoke(int.class, new Object[]{handle, priorityClass});
                    Function.getFunction("kernel32", "CloseHandle", Function.ALT_CONVENTION)
                        .invoke(int.class, new Object[]{handle});
                }
            }
        } catch (Throwable ignored) {
            // Priority is an optimisation only.
        }
    }

    private static ProcessBuilder.Redirect nullRedirect() {
        return ProcessBuilder.Redirect.to(new File(isWindows() ? "NUL" : "/dev/null"));
    }
    private static long getProcessPid(Process p) {
        if (p == null) return -1L;
        try {
            Method m = Process.class.getMethod("pid");
            Object res = m.invoke(p);
            if (res instanceof Long) return ((Long) res).longValue();
        } catch (Throwable ignored) {}
        return -1L;
    }
    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    private Path cacheFile() {
        return this.logFile.resolveSibling("encoder-cache.txt");
    }

    /** Remembers the working encoder between game launches, so probing happens once. */
    private EncoderProfile readDiskCache(String key, List<EncoderProfile> candidates) {
        try {
            List<String> lines = Files.readAllLines(cacheFile(), StandardCharsets.UTF_8);
            if (lines.size() >= 2 && lines.get(0).equals(key)) {
                for (EncoderProfile c : candidates) {
                    if (c.id().equals(lines.get(1))) {
                        return c;
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private void writeDiskCache(String key, EncoderProfile profile) {
        try {
            Files.write(cacheFile(), Arrays.asList(key, profile.id()), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private void forgetCachedEncoder() {
        PROBE_CACHE.clear();
        try {
            Files.deleteIfExists(cacheFile());
        } catch (IOException ignored) {
        }
    }

    /** Kills a session that was cancelled before recording anything. */
    public void abort() {
        this.running.set(false);
        if (this.process != null) {
            this.process.destroyForcibly();
        }
        if (this.writerThread != null) {
            try {
                this.writerThread.join(2000L);
                this.process.waitFor(2L, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        closeQuietly(this.audioFileOut);
        this.framePool.close();
        try {
            Files.deleteIfExists(this.tempVideoFile);
            Files.deleteIfExists(this.tempAudioFile);
        } catch (IOException ignored) {
        }
    }

    public Path finish() {
        this.running.set(false);
        if (this.writerThread != null) {
            try {
                this.writerThread.join(120_000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        closeQuietly(this.videoOut);
        closeQuietly(this.audioFileOut);
        int exitCode = -1;
        if (this.process != null) {
            try {
                boolean exited = this.process.waitFor(30L, TimeUnit.SECONDS);
                if (!exited) {
                    this.process.destroyForcibly();
                } else {
                    exitCode = this.process.exitValue();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                this.process.destroyForcibly();
            }
        }
        this.framePool.close();
        if (exitCode != 0) {
            forgetCachedEncoder();
        }
        try {
            if (!Files.exists(this.tempVideoFile) || Files.size(this.tempVideoFile) == 0L) {
                Files.deleteIfExists(this.tempAudioFile);
                Files.deleteIfExists(this.tempVideoFile);
                if (this.onFatalError != null) {
                    String detail = readLastLogLine();
                    String msg = detail.isEmpty()
                        ? "FFmpeg exited (" + exitCode + "). See config/literec/ffmpeg-last.log"
                        : "FFmpeg (" + exitCode + "): " + detail;
                    this.onFatalError.accept(msg);
                }
                return null;
            }
            if (this.recordAudio && Files.exists(this.tempAudioFile) && this.audioBytesWritten > 4096L) {
                boolean muxed = muxAudioAndVideo();
                if (muxed && Files.exists(this.finalOutputFile) && Files.size(this.finalOutputFile) > 0L) {
                    Files.deleteIfExists(this.tempVideoFile);
                    Files.deleteIfExists(this.tempAudioFile);
                    return this.finalOutputFile;
                }
            }
            Files.deleteIfExists(this.tempAudioFile);
            Files.move(this.tempVideoFile, this.finalOutputFile, StandardCopyOption.REPLACE_EXISTING);
            return this.finalOutputFile;
        } catch (IOException e) {
            if (this.onFatalError != null) {
                this.onFatalError.accept("Failed finalizing MP4: " + e.getMessage());
            }
            return null;
        }
    }

    private String readLastLogLine() {
        try {
            if (!Files.exists(this.logFile)) {
                return "";
            }
            List<String> lines = Files.readAllLines(this.logFile, StandardCharsets.UTF_8);
            for (int i = lines.size() - 1; i >= 0; i--) {
                String line = lines.get(i).trim();
                if (!line.isEmpty()) {
                    return line.length() > 90 ? line.substring(0, 87) + "..." : line;
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private boolean muxAudioAndVideo() {
        try {
            Process mux = new ProcessBuilder(
                this.ffmpegBinary.toAbsolutePath().toString(),
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                this.tempVideoFile.toAbsolutePath().toString(),
                "-f",
                "s16le",
                "-ar",
                "48000",
                "-ac",
                "2",
                "-i",
                this.tempAudioFile.toAbsolutePath().toString(),
                "-c:v",
                "copy",
                "-c:a",
                "aac",
                "-b:a",
                "128k",
                "-threads",
                "1",
                "-movflags",
                "+faststart",
                this.finalOutputFile.toAbsolutePath().toString()
            )
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(this.logFile.toFile()))
                .start();
            lowerPriority(mux);
            boolean done = mux.waitFor(10L, TimeUnit.MINUTES);
            if (!done) {
                mux.destroyForcibly();
            }
            return done && mux.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    private enum ProfileVariant {
        DEFAULT,
        LOW_POWER,
        FALLBACK
    }

    private static final class EncoderProfile {
        final EncoderType type;
        final ProfileVariant variant;
        final String device;
        final String label;

        String id() {
            return this.type.name() + ":" + this.variant.name() + ":" + this.device;
        }

        EncoderProfile(EncoderType type, ProfileVariant variant, String device, String label) {
            this.type = type;
            this.variant = variant;
            this.device = device;
            this.label = label;
        }
    }
}
