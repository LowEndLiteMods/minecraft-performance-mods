package com.eterna.literec.core.capture;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

public final class PngWriter {
    private static final byte[] PNG_SIGNATURE = new byte[]{-119, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] TYPE_IHDR = "IHDR".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] TYPE_IDAT = "IDAT".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] TYPE_IEND = "IEND".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] EMPTY = new byte[0];
    private static final int IDAT_CHUNK_SIZE = 65536;

    private PngWriter() {
    }

    public static void writeRgbaPng(Path output, int width, int height, byte[] srcPixels, int srcOffset, int rowStride, boolean bgra) throws IOException {
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        CRC32 crc = new CRC32();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (BufferedOutputStream raw = new BufferedOutputStream(Files.newOutputStream(output), 65536)) {
            raw.write(PNG_SIGNATURE);
            writeChunk(raw, TYPE_IHDR, ihdr(width, height), crc);

            int rowLen = width * 4;
            byte[] row = new byte[1 + rowLen];
            byte[] outBuf = new byte[IDAT_CHUNK_SIZE];

            for (int y = 0; y < height; y++) {
                row[0] = 0;
                int base = srcOffset + y * rowStride;
                if (bgra) {
                    for (int x = 0; x < width; x++) {
                        int si = base + x * 4;
                        int di = 1 + x * 4;
                        row[di] = srcPixels[si + 2];
                        row[di + 1] = srcPixels[si + 1];
                        row[di + 2] = srcPixels[si];
                        row[di + 3] = srcPixels[si + 3];
                    }
                } else {
                    System.arraycopy(srcPixels, base, row, 1, rowLen);
                }
                deflateAndStream(deflater, row, outBuf, raw, crc);
            }
            deflater.finish();
            while (!deflater.finished()) {
                int produced = deflater.deflate(outBuf);
                if (produced > 0) {
                    writeChunk(raw, TYPE_IDAT, outBuf, produced, crc);
                }
            }
            writeChunk(raw, TYPE_IEND, EMPTY, 0, crc);
        } finally {
            // Always release native zlib state immediately so screenshots never leak off-heap memory.
            deflater.end();
        }
    }

    public static void writeRgbaPng(Path output, int width, int height, ByteBuffer srcPixels, boolean bgra) throws IOException {
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        ByteBuffer src = srcPixels.duplicate();
        src.position(0);
        CRC32 crc = new CRC32();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (BufferedOutputStream raw = new BufferedOutputStream(Files.newOutputStream(output), 65536)) {
            raw.write(PNG_SIGNATURE);
            writeChunk(raw, TYPE_IHDR, ihdr(width, height), crc);

            int rowLen = width * 4;
            byte[] row = new byte[1 + rowLen];
            byte[] rowTemp = bgra ? new byte[rowLen] : null;
            byte[] outBuf = new byte[IDAT_CHUNK_SIZE];

            for (int y = 0; y < height; y++) {
                row[0] = 0;
                if (bgra) {
                    src.get(rowTemp, 0, rowLen);
                    for (int x = 0; x < width; x++) {
                        int si = x * 4;
                        int di = 1 + si;
                        row[di] = rowTemp[si + 2];
                        row[di + 1] = rowTemp[si + 1];
                        row[di + 2] = rowTemp[si];
                        row[di + 3] = rowTemp[si + 3];
                    }
                } else {
                    src.get(row, 1, rowLen);
                }
                deflateAndStream(deflater, row, outBuf, raw, crc);
            }
            deflater.finish();
            while (!deflater.finished()) {
                int produced = deflater.deflate(outBuf);
                if (produced > 0) {
                    writeChunk(raw, TYPE_IDAT, outBuf, produced, crc);
                }
            }
            writeChunk(raw, TYPE_IEND, EMPTY, 0, crc);
        } finally {
            deflater.end();
        }
    }

    private static void deflateAndStream(Deflater deflater, byte[] input, byte[] outBuf, OutputStream raw, CRC32 crc) throws IOException {
        deflater.setInput(input);
        while (!deflater.needsInput()) {
            int produced = deflater.deflate(outBuf);
            if (produced > 0) {
                writeChunk(raw, TYPE_IDAT, outBuf, produced, crc);
            }
        }
    }

    private static byte[] ihdr(int width, int height) {
        byte[] b = new byte[13];
        putInt(b, 0, width);
        putInt(b, 4, height);
        b[8] = 8;
        b[9] = 6;
        b[10] = 0;
        b[11] = 0;
        b[12] = 0;
        return b;
    }

    private static void writeChunk(OutputStream out, byte[] typeBytes, byte[] data, CRC32 crc) throws IOException {
        writeChunk(out, typeBytes, data, data.length, crc);
    }

    private static void writeChunk(OutputStream out, byte[] typeBytes, byte[] data, int length, CRC32 crc) throws IOException {
        byte[] len = new byte[4];
        putInt(len, 0, length);
        out.write(len);
        out.write(typeBytes);
        if (length > 0) {
            out.write(data, 0, length);
        }
        crc.reset();
        crc.update(typeBytes);
        if (length > 0) {
            crc.update(data, 0, length);
        }
        byte[] crcBytes = new byte[4];
        putInt(crcBytes, 0, (int) crc.getValue());
        out.write(crcBytes);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 24 & 0xFF);
        b[off + 1] = (byte) (v >>> 16 & 0xFF);
        b[off + 2] = (byte) (v >>> 8 & 0xFF);
        b[off + 3] = (byte) (v & 0xFF);
    }
}
