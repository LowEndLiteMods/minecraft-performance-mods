package com.eterna.literec.mc12111.capture;

import com.mojang.blaze3d.audio.SoundBuffer;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Software audio mixer capturing Minecraft sound effects (clicks, blocks, steps, combat, mobs)
 * directly from SoundBuffer buffers into a 48kHz stereo 16-bit PCM ring buffer.
 * Works across all Windows, Linux, and macOS drivers without loopback hardware.
 */
public class OpenAlAudioCapturer {

    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = 4; // 16-bit stereo
    private static final int RING_CAPACITY = SAMPLE_RATE * BYTES_PER_FRAME * 2; // 2 sec ring

    public static final class PcmClip {
        public final short[] samples; // stereo interleaved 48kHz
        public final int frameCount;

        PcmClip(short[] samples) {
            this.samples = samples;
            this.frameCount = samples.length / 2;
        }
    }

    private static final class ActiveVoice {
        final PcmClip clip;
        final float volume;
        final float pitch;
        double positionFrames = 0.0;

        ActiveVoice(PcmClip clip, float volume, float pitch) {
            this.clip = clip;
            this.volume = Math.max(0.0f, Math.min(1.5f, volume));
            this.pitch = Math.max(0.25f, Math.min(2.5f, pitch));
        }
    }

    private final Map<SoundBuffer, PcmClip> clipCache =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final List<ActiveVoice> activeVoices = new ArrayList<>();
    private final int[] mixScratch = new int[(SAMPLE_RATE / 20) * CHANNELS];
    private final byte[] tickOutScratch = new byte[(SAMPLE_RATE / 20) * BYTES_PER_FRAME];

    private final byte[] ring = new byte[RING_CAPACITY];
    private int writePos = 0;
    private int readPos = 0;
    private int available = 0;

    public void cacheSoundBuffer(SoundBuffer sound, ByteBuffer rawPcm, AudioFormat format) {
        if (sound == null || rawPcm == null || format == null || clipCache.containsKey(sound)) {
            return;
        }
        try {
            ByteBuffer dup = rawPcm.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            dup.rewind();
            int srcRate = Math.max(8000, Math.round(format.getSampleRate()));
            int srcChannels = Math.max(1, Math.min(2, format.getChannels()));
            int bits = format.getSampleSizeInBits();
            if (bits != 16 && bits != 8) return;

            int bytesPerSample = bits / 8;
            int srcFrames = dup.remaining() / (bytesPerSample * srcChannels);
            if (srcFrames <= 0) return;

            double ratio = (double) SAMPLE_RATE / srcRate;
            int dstFrames = Math.max(1, (int) Math.round(srcFrames * ratio));
            short[] stereo48k = new short[dstFrames * 2];

            for (int i = 0; i < dstFrames; i++) {
                int srcIdx = Math.min(srcFrames - 1, (int) (i / ratio));
                int byteOffset = srcIdx * srcChannels * bytesPerSample;
                short left = readSample(dup, byteOffset, bits);
                short right = srcChannels == 2
                        ? readSample(dup, byteOffset + bytesPerSample, bits)
                        : left;
                stereo48k[i * 2] = left;
                stereo48k[i * 2 + 1] = right;
            }
            clipCache.put(sound, new PcmClip(stereo48k));
        } catch (Throwable ignored) {
        }
    }

    private static short readSample(ByteBuffer buf, int offset, int bits) {
        if (bits == 16) {
            return buf.getShort(offset);
        }
        int unsigned = buf.get(offset) & 0xFF;
        return (short) ((unsigned - 128) << 8);
    }

    public PcmClip getClip(SoundBuffer sound) {
        return sound == null ? null : clipCache.get(sound);
    }

    public synchronized void playClip(PcmClip clip, float volume, float pitch) {
        if (clip == null || volume <= 0.005f) return;
        if (activeVoices.size() >= 32) {
            activeVoices.remove(0);
        }
        activeVoices.add(new ActiveVoice(clip, volume, pitch));
    }

    public synchronized void tickCapture(boolean isRecording) {
        if (!isRecording) {
            activeVoices.clear();
            readPos = writePos;
            available = 0;
            return;
        }

        int framesPerTick = SAMPLE_RATE / 20; // 2400 stereo frames per 50ms tick
        if (activeVoices.isEmpty()) {
            java.util.Arrays.fill(tickOutScratch, (byte) 0);
            pushBytes(tickOutScratch, tickOutScratch.length);
            return;
        }
        java.util.Arrays.fill(mixScratch, 0);

        Iterator<ActiveVoice> it = activeVoices.iterator();
        while (it.hasNext()) {
            ActiveVoice v = it.next();
            for (int f = 0; f < framesPerTick; f++) {
                int idx = (int) v.positionFrames;
                if (idx >= v.clip.frameCount) {
                    it.remove();
                    break;
                }
                int sIdx = idx * 2;
                mixScratch[f * 2] += Math.round(v.clip.samples[sIdx] * v.volume);
                mixScratch[f * 2 + 1] += Math.round(v.clip.samples[sIdx + 1] * v.volume);
                v.positionFrames += v.pitch;
            }
        }

        for (int i = 0; i < framesPerTick * 2; i++) {
            int clamped = Math.max(-32768, Math.min(32767, mixScratch[i]));
            tickOutScratch[i * 2] = (byte) (clamped & 0xFF);
            tickOutScratch[i * 2 + 1] = (byte) ((clamped >> 8) & 0xFF);
        }

        pushBytes(tickOutScratch, tickOutScratch.length);
    }

    private void pushBytes(byte[] data, int length) {
        for (int i = 0; i < length; i++) {
            ring[writePos] = data[i];
            writePos = (writePos + 1) % RING_CAPACITY;
            if (available < RING_CAPACITY) {
                available++;
            } else {
                readPos = (readPos + 1) % RING_CAPACITY;
            }
        }
    }

    public synchronized int drain(byte[] out) {
        int toRead = Math.min(out.length, available);
        if (toRead <= 0) {
            return 0;
        }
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
