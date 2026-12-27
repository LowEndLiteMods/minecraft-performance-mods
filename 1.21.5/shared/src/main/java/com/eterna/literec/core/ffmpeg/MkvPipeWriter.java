package com.eterna.literec.core.ffmpeg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Minimal live Matroska stream of uncompressed frames. Unlike a headerless rawvideo pipe it carries a timestamp
 * with every picture, so a frame is sent once and simply stays on screen until the next one. No duplicates.
 * The timestamp unit is one video frame.
 */
final class MkvPipeWriter {
    private final OutputStream out;
    private final byte[] scratch = new byte[1024 * 1024];

    MkvPipeWriter(OutputStream out) {
        this.out = out;
    }

    void writeHeader(int width, int height, int fps, boolean nv12) throws IOException {
        this.out.write(element(0x1A45DFA3,
            join(number(0x4286, 1), number(0x42F7, 1), number(0x42F2, 4), number(0x42F3, 8),
                text(0x4282, "matroska"), number(0x4287, 4), number(0x4285, 2))));
        // Segment of unknown size (live stream)
        this.out.write(new byte[]{0x18, 0x53, (byte) 0x80, 0x67, 0x01, -1, -1, -1, -1, -1, -1, -1});
        this.out.write(element(0x1549A966, join(number(0x2AD7B1, Math.round(1e9 / fps)),
            text(0x4D80, "LiteRec"), text(0x5741, "LiteRec"))));
        byte[] video = element(0xE0, join(number(0xB0, width), number(0xBA, height),
            text(0x2EB524, nv12 ? "NV12" : "BGRA")));
        byte[] track = element(0xAE, join(number(0xD7, 1), number(0x73C5, 1), number(0x83, 1), number(0x9C, 0),
            text(0x86, "V_UNCOMPRESSED"), video));
        this.out.write(element(0x1654AE6B, track));
        this.out.flush();
    }

    /** Writes one picture shown from video frame {@code index} on. Indices must increase. */
    void writeFrame(long index, ByteBuffer pixels) throws IOException {
        pixels.rewind();
        int size = pixels.remaining();
        byte[] time = number(0xE7, index);
        long blockBody = 4L + size; // track, int16 offset, flags
        long clusterBody = time.length + 1 + 8 + blockBody;
        this.out.write(join(id(0x1F43B675), length(clusterBody), time,
            id(0xA3), length(blockBody), new byte[]{(byte) 0x81, 0, 0, (byte) 0x80}));
        while (pixels.hasRemaining()) {
            int chunk = Math.min(this.scratch.length, pixels.remaining());
            pixels.get(this.scratch, 0, chunk);
            this.out.write(this.scratch, 0, chunk);
        }
        this.out.flush();
    }

    private static byte[] id(int id) {
        int bytes = id > 0xFFFFFF ? 4 : id > 0xFFFF ? 3 : id > 0xFF ? 2 : 1;
        byte[] b = new byte[bytes];
        for (int i = 0; i < bytes; i++) {
            b[i] = (byte) (id >>> (8 * (bytes - 1 - i)));
        }
        return b;
    }

    /** 8-byte EBML size. */
    private static byte[] length(long value) {
        return ByteBuffer.allocate(8).putLong(value | 0x0100000000000000L).array();
    }

    private static byte[] element(int id, byte[] body) {
        return join(id(id), length(body.length), body);
    }

    private static byte[] number(int id, long value) {
        return element(id, ByteBuffer.allocate(8).putLong(value).array());
    }

    private static byte[] text(int id, String value) {
        return element(id, value.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            bytes.write(p, 0, p.length);
        }
        return bytes.toByteArray();
    }
}
