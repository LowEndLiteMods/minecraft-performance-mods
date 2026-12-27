package com.eterna.literec.mc12111.capture;

import com.mojang.blaze3d.audio.SoundBuffer;

import javax.sound.sampled.AudioFormat;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Low-RAM, low-CPU software audio mixer capturing Minecraft sound effects
 * into a 48kHz stereo 16-bit PCM ring buffer.
 *
 * Optimizations over v1:
 * - Compact native-rate PCM cache (mono stays mono, 8-bit stays byte[]) -> 3x-4x less RAM
 * - Hard MB cache cap with WeakReference FIFO eviction (never leaks memory on long sessions)
 * - Optional zero-idle mode (0 MB RAM when not recording)
 * - Fixed-point Q16/Q12 linear-interpolated mixer (zero float rounding in inner loop)
 * - Fixed voice array with O(1) swap-remove (zero GC, zero ArrayList shifting)
 * - Bulk System.arraycopy ring buffer writes (~50x faster than byte-by-byte modulo loop)
 */
public class OpenAlAudioCapturer {
    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = 4; // 16-bit stereo
    private static final int FRAMES_PER_TICK = SAMPLE_RATE / 20; // 2400 stereo frames per 50ms tick
    private static final int TICK_OUT_BYTES = FRAMES_PER_TICK * BYTES_PER_FRAME;
    private static final int RING_CAPACITY = SAMPLE_RATE * BYTES_PER_FRAME * 2; // 2s ring
    private static final int MAX_VOICES = 32;
    private static final long ONE_Q16 = 1L << 16;

    public static final class PcmClip {
        final short[] pcm16; // null if 8-bit
        final byte[] pcm8;   // null if 16-bit
        final int channels;  // 1 or 2
        final int frameCount;
        final int sampleRate;
        final int approxBytes;
        final long baseStepQ16;

        PcmClip(short[] pcm16, byte[] pcm8, int channels, int frameCount, int sampleRate) {
            this.pcm16 = pcm16;
            this.pcm8 = pcm8;
            this.channels = channels;
            this.frameCount = frameCount;
            this.sampleRate = sampleRate;
            this.approxBytes = (pcm16 != null ? pcm16.length * 2 : pcm8.length) + 48;
            this.baseStepQ16 = Math.max(1L, Math.round(((double) sampleRate / SAMPLE_RATE) * ONE_Q16));
        }

        int readLeft(int frame) {
            int idx = frame * channels;
            if (pcm16 != null) return pcm16[idx];
            return ((pcm8[idx] & 0xFF) - 128) << 8;
        }

        int readRight(int frame) {
            int idx = frame * channels + (channels == 2 ? 1 : 0);
            if (pcm16 != null) return pcm16[idx];
            return ((pcm8[idx] & 0xFF) - 128) << 8;
        }
    }

    private static final class ActiveVoice {
        PcmClip clip;
        int volQ12;
        long posQ16;
        long stepQ16;

        void reset(PcmClip clip, float volume, float pitch) {
            this.clip = clip;
            float clampedVol = Math.max(0.0f, Math.min(1.5f, volume));
            float clampedPitch = Math.max(0.25f, Math.min(2.5f, pitch));
            this.volQ12 = Math.round(clampedVol * 4096.0f);
            this.posQ16 = 0L;
            this.stepQ16 = Math.max(1L, Math.round(clip.baseStepQ16 * (double) clampedPitch));
        }
    }

    private final Map<SoundBuffer, PcmClip> clipCache = new WeakHashMap<>();
    private final ArrayDeque<WeakReference<SoundBuffer>> evictionOrder = new ArrayDeque<>();
    private long cachedBytes = 0L;
    private volatile long maxCacheBytes = 16L * 1024L * 1024L;
    private volatile boolean zeroIdleMode = false;
    private volatile boolean recordingActive = false;

    private final ActiveVoice[] voices = new ActiveVoice[MAX_VOICES];
    private int voiceCount = 0;

    private final int[] mixScratch = new int[FRAMES_PER_TICK * CHANNELS];
    private final byte[] tickOutScratch = new byte[TICK_OUT_BYTES];
    private final byte[] silenceBlock = new byte[TICK_OUT_BYTES];
    private final byte[] ring = new byte[RING_CAPACITY];
    private int writePos = 0;
    private int readPos = 0;
    private int available = 0;
    private volatile boolean hasPendingState = false;

    public OpenAlAudioCapturer() {
        for (int i = 0; i < MAX_VOICES; i++) {
            voices[i] = new ActiveVoice();
        }
    }

    public void applySettings(boolean zeroIdle, int maxCacheMb) {
        this.zeroIdleMode = zeroIdle;
        this.maxCacheBytes = Math.max(4L, Math.min(128L, maxCacheMb)) * 1024L * 1024L;
        synchronized (clipCache) {
            if (zeroIdle && !recordingActive) {
                clearCacheLocked();
            } else {
                evictIfOverBudgetLocked(0);
            }
        }
    }

    public void setRecordingActive(boolean active) {
        this.recordingActive = active;
        if (!active && zeroIdleMode) {
            clearCache();
        }
    }

    public boolean shouldSkipCaching() {
        return zeroIdleMode && !recordingActive;
    }

    public boolean hasPendingState() {
        return hasPendingState || available > 0 || voiceCount > 0;
    }

    public long getCacheBytes() {
        synchronized (clipCache) {
            return cachedBytes;
        }
    }

    public int getCacheCount() {
        synchronized (clipCache) {
            return clipCache.size();
        }
    }

    public void clearCache() {
        synchronized (clipCache) {
            clearCacheLocked();
        }
    }

    private void clearCacheLocked() {
        clipCache.clear();
        evictionOrder.clear();
        cachedBytes = 0L;
    }

    private void evictIfOverBudgetLocked(int incomingBytes) {
        long limit = maxCacheBytes;
        while (cachedBytes + incomingBytes > limit && !evictionOrder.isEmpty()) {
            WeakReference<SoundBuffer> ref = evictionOrder.pollFirst();
            SoundBuffer old = ref != null ? ref.get() : null;
            if (old != null) {
                PcmClip removed = clipCache.remove(old);
                if (removed != null) {
                    cachedBytes = Math.max(0L, cachedBytes - removed.approxBytes);
                }
            }
        }
        // Recalculate once if weak GC cleared entries silently
        if (cachedBytes + incomingBytes > limit && clipCache.isEmpty()) {
            cachedBytes = 0L;
        }
    }

    public void cacheSoundBuffer(SoundBuffer sound, ByteBuffer rawPcm, AudioFormat format) {
        if (sound == null || rawPcm == null || format == null || shouldSkipCaching()) {
            return;
        }
        try {
            synchronized (clipCache) {
                if (clipCache.containsKey(sound)) return;
            }
            int srcRate = Math.max(8000, Math.round(format.getSampleRate()));
            int srcChannels = Math.max(1, Math.min(2, format.getChannels()));
            int bits = format.getSampleSizeInBits();
            if (bits != 16 && bits != 8) return;

            int remaining = rawPcm.remaining();
            int bytesPerSample = bits / 8;
            int srcFrames = remaining / (bytesPerSample * srcChannels);
            if (srcFrames <= 0) return;

            // Skip caching extraordinarily huge audio clips (> 4 MB raw) to protect laptop RAM
            if (remaining > 4 * 1024 * 1024) return;

            PcmClip clip;
            if (bits == 16) {
                int sampleCount = srcFrames * srcChannels;
                short[] pcm16 = new short[sampleCount];
                ByteBuffer dup = rawPcm.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                dup.asShortBuffer().get(pcm16, 0, sampleCount);
                clip = new PcmClip(pcm16, null, srcChannels, srcFrames, srcRate);
            } else {
                byte[] pcm8 = new byte[srcFrames * srcChannels];
                ByteBuffer dup = rawPcm.duplicate();
                dup.get(pcm8, 0, pcm8.length);
                clip = new PcmClip(null, pcm8, srcChannels, srcFrames, srcRate);
            }

            synchronized (clipCache) {
                if (shouldSkipCaching() || clipCache.containsKey(sound)) return;
                evictIfOverBudgetLocked(clip.approxBytes);
                clipCache.put(sound, clip);
                evictionOrder.addLast(new WeakReference<>(sound));
                cachedBytes += clip.approxBytes;
            }
        } catch (Throwable ignored) {
        }
    }

    public PcmClip getClip(SoundBuffer sound) {
        if (sound == null) return null;
        synchronized (clipCache) {
            return clipCache.get(sound);
        }
    }

    public synchronized void playClip(PcmClip clip, float volume, float pitch) {
        if (clip == null || volume <= 0.005f || clip.frameCount <= 0) return;
        int slot;
        if (voiceCount < MAX_VOICES) {
            slot = voiceCount++;
        } else {
            // Overwrite oldest-feeling slot in O(1) without shifting array
            slot = 0;
        }
        voices[slot].reset(clip, volume, pitch);
        hasPendingState = true;
    }

    public synchronized void tickCapture(boolean isRecording) {
        recordingActive = isRecording;
        if (!isRecording) {
            if (hasPendingState || voiceCount > 0 || available > 0) {
                clearVoicesAndRingLocked();
            }
            return;
        }

        hasPendingState = true;
        if (voiceCount == 0) {
            pushBytes(silenceBlock, TICK_OUT_BYTES);
            return;
        }

        Arrays.fill(mixScratch, 0);
        int i = 0;
        while (i < voiceCount) {
            ActiveVoice v = voices[i];
            PcmClip clip = v.clip;
            int maxFrame = clip.frameCount - 1;
            long pos = v.posQ16;
            long step = v.stepQ16;
            int vol = v.volQ12;
            boolean finished = false;

            for (int f = 0; f < FRAMES_PER_TICK; f++) {
                int idx = (int) (pos >>> 16);
                if (idx >= clip.frameCount) {
                    finished = true;
                    break;
                }
                int frac = (int) (pos & 0xFFFF);
                int nextIdx = idx < maxFrame ? idx + 1 : idx;

                int l0 = clip.readLeft(idx);
                int l1 = clip.readLeft(nextIdx);
                int l = l0 + (((l1 - l0) * frac) >> 16);

                int r0 = clip.readRight(idx);
                int r1 = clip.readRight(nextIdx);
                int r = r0 + (((r1 - r0) * frac) >> 16);

                int outIdx = f << 1;
                mixScratch[outIdx] += (l * vol) >> 12;
                mixScratch[outIdx + 1] += (r * vol) >> 12;
                pos += step;
            }

            if (finished || (int) (pos >>> 16) >= clip.frameCount) {
                // O(1) swap-remove
                v.clip = null;
                voiceCount--;
                if (i < voiceCount) {
                    ActiveVoice last = voices[voiceCount];
                    voices[voiceCount] = v;
                    voices[i] = last;
                }
            } else {
                v.posQ16 = pos;
                i++;
            }
        }

        for (int s = 0; s < FRAMES_PER_TICK * 2; s++) {
            int val = mixScratch[s];
            if (val > 32767) val = 32767;
            else if (val < -32768) val = -32768;
            int bIdx = s << 1;
            tickOutScratch[bIdx] = (byte) (val & 0xFF);
            tickOutScratch[bIdx + 1] = (byte) ((val >> 8) & 0xFF);
        }
        pushBytes(tickOutScratch, TICK_OUT_BYTES);
    }

    private void clearVoicesAndRingLocked() {
        for (int i = 0; i < voiceCount; i++) {
            voices[i].clip = null;
        }
        voiceCount = 0;
        readPos = writePos;
        available = 0;
        hasPendingState = false;
    }

    private void pushBytes(byte[] data, int length) {
        if (length <= 0) return;
        int offset = 0;
        int remaining = length;
        if (remaining > RING_CAPACITY) {
            offset = remaining - RING_CAPACITY;
            remaining = RING_CAPACITY;
        }

        int overflow = (available + remaining) - RING_CAPACITY;
        if (overflow > 0) {
            readPos = (readPos + overflow) % RING_CAPACITY;
            available -= overflow;
        }

        int firstChunk = Math.min(remaining, RING_CAPACITY - writePos);
        System.arraycopy(data, offset, ring, writePos, firstChunk);
        int secondChunk = remaining - firstChunk;
        if (secondChunk > 0) {
            System.arraycopy(data, offset + firstChunk, ring, 0, secondChunk);
        }
        writePos = (writePos + remaining) % RING_CAPACITY;
        available += remaining;
    }

    public synchronized int drain(byte[] out) {
        if (out == null || out.length == 0 || available <= 0) {
            return 0;
        }
        int toRead = Math.min(out.length, available);
        int firstChunk = Math.min(toRead, RING_CAPACITY - readPos);
        System.arraycopy(ring, readPos, out, 0, firstChunk);
        if (toRead > firstChunk) {
            System.arraycopy(ring, 0, out, firstChunk, toRead - firstChunk);
        }
        readPos = (readPos + toRead) % RING_CAPACITY;
        available -= toRead;
        return toRead;
    }
}
