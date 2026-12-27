package com.eterna.literec.mc2641.capture;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.eterna.literec.core.capture.PngWriter;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Frame capture for weak laptops / iGPUs:
 * - GPU converts to NV12, so only 1.5 bytes per pixel travel to the CPU
 * - 4-slot PBO ring with fences; the render thread never waits for the GPU
 * - no extra scaling pass when the recording size matches the window
 */
public class AsyncPboCapturer {
    private static final int PBO_COUNT = 4;

    private final Nv12Converter converter = new Nv12Converter();
    private final int[] viewport = new int[4];
    private final int[] pboIds = new int[PBO_COUNT];
    private final long[] pboFences = new long[PBO_COUNT];
    private final long[] pboIndex = new long[PBO_COUNT];
    private int writeIndex;
    private int readIndex;
    private int pending;

    // Intermediate RGBA target, used for scaling and for the BGRA fallback only.
    private int scaleFbo;
    private int scaleTex;
    // Packed NV12 target.
    private int nv12Fbo;
    private int nv12Tex;
    private int readFbo;
    private int readTexId = -1;
    private Class<?> cachedGlTextureClass;
    private Method cachedGlIdMethod;
    private int width = -1;
    private int height = -1;
    private boolean nv12;

    private static final ThreadPoolExecutor SCREENSHOT_EXECUTOR = createScreenshotExecutor();

    private static ThreadPoolExecutor createScreenshotExecutor() {
        ThreadPoolExecutor exec = new ThreadPoolExecutor(
                1, 1, 15L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(4),
                r -> {
                    Thread t = new Thread(r, "LiteRec-ScreenshotWrite");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY + 1);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        exec.allowCoreThreadTimeOut(true);
        return exec;
    }


    private int resolveColorTextureId(RenderTarget target) {
        try {
            GpuTexture color = target.getColorTexture();
            if (color == null || color.isClosed()) return -1;
            Class<?> cls = color.getClass();
            if (!"com.mojang.renderpearl.backend.opengl.GlTexture".equals(cls.getName())) return -1;
            if (cachedGlTextureClass != cls || cachedGlIdMethod == null) {
                Method m = cls.getMethod("glId");
                m.setAccessible(true);
                cachedGlTextureClass = cls;
                cachedGlIdMethod = m;
            }
            Object result = cachedGlIdMethod.invoke(color);
            return result instanceof Integer ? ((Integer) result).intValue() : -1;
        } catch (Throwable ignored) {}
        return -1;
    }
    private int resolveFramebufferId(RenderTarget target) {
        int texId = resolveColorTextureId(target);
        if (texId > 0) {
            if (readFbo == 0) readFbo = GL30.glGenFramebuffers();
            if (readTexId != texId) {
                int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texId, 0);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
                readTexId = texId;
            }
            return readFbo;
        }
        return 0;
    }

    public boolean hasAllocatedResources() {
        return pboIds[0] != 0;
    }

    /** Allocates GPU objects for a session. Returns true when frames will be NV12, false for BGRA. */
    public boolean prepare(int targetWidth, int targetHeight) {
        cleanup();
        width = targetWidth;
        height = targetHeight;
        nv12 = converter.ensure();

        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        for (int i = 0; i < PBO_COUNT; i++) {
            pboIds[i] = GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pboIds[i]);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, frameBytes(), GL15.GL_STREAM_READ);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
        return nv12;
    }

    public int frameBytes() {
        return nv12 ? width * height * 3 / 2 : width * height * 4;
    }

    /** Drops frames still in flight (start, resume after pause). */
    public void discardPending() {
        for (int i = 0; i < PBO_COUNT; i++) {
            deleteFence(i);
        }
        pending = 0;
        readIndex = 0;
        writeIndex = 0;
    }

    private static int[] createTarget(int w, int h) {
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
        int fbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevFbo);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        return new int[]{fbo, tex};
    }

    private static void resetPackState() {
        GL11.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, GL11.GL_FALSE);
        GL11.glPixelStorei(GL11.GL_PACK_LSB_FIRST, GL11.GL_FALSE);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
    }

    private void deleteFence(int slot) {
        if (pboFences[slot] != 0L) {
            GL32.glDeleteSync(pboFences[slot]);
            pboFences[slot] = 0L;
        }
    }

    /** Fills {@code destination} with the oldest finished picture. Never blocks. Returns its index or -1. */
    public long collectFrame(ByteBuffer destination) {
        if (pending == 0 || GL32.glClientWaitSync(pboFences[readIndex], 0, 0L) == GL32.GL_TIMEOUT_EXPIRED) {
            return -1L;
        }
        int bytes = frameBytes();
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        long index = -1L;
        deleteFence(readIndex);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pboIds[readIndex]);
        ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, bytes, GL30.GL_MAP_READ_BIT);
        if (mapped != null) {
            destination.clear();
            MemoryUtil.memCopy(MemoryUtil.memAddress(mapped), MemoryUtil.memAddress(destination), bytes);
            destination.limit(bytes);
            GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
            index = pboIndex[readIndex];
        }
        readIndex = (readIndex + 1) % PBO_COUNT;
        pending--;
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
        return index;
    }

    /** Starts the readback of the current picture. Never blocks; false when all buffers are busy. */
    public boolean queueFrame(Minecraft client, long index) {
        RenderTarget mainFb = client.gameRenderer.mainRenderTarget();
        if (mainFb == null || mainFb.width <= 0 || mainFb.height <= 0 || pboIds[0] == 0 || pending >= PBO_COUNT) {
            return false;
        }
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        if (resolveFramebufferId(mainFb) == 0) return false;
        pboIndex[writeIndex] = index;
        enqueueReadback(mainFb);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
        return true;
    }

    private void enqueueReadback(RenderTarget mainFb) {
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);

        // Same size (up to the 4/2 pixel rounding): sample Minecraft's texture directly, just cropping.
        int dw = mainFb.width - width;
        int dh = mainFb.height - height;
        int srcTexId = resolveColorTextureId(mainFb);
        boolean direct = nv12 && srcTexId > 0 && dw >= 0 && dw < 4 && dh >= 0 && dh < 2;

        if (!direct) {
            if (scaleFbo == 0) {
                int[] t = createTarget(width, height);
                scaleFbo = t[0];
                scaleTex = t[1];
            }
            int filter = dw == 0 && dh == 0 ? GL11.GL_NEAREST : GL11.GL_LINEAR;
            int mainFbFbo = resolveFramebufferId(mainFb);
            if (mainFbFbo == 0) { if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo); GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo); return; }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFbFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, scaleFbo);
            // Scale + vertical flip on the GPU.
            GL30.glBlitFramebuffer(0, mainFb.height, mainFb.width, 0, 0, 0, width, height,
                    GL11.GL_COLOR_BUFFER_BIT, filter);
        }

        int readFbo = scaleFbo;
        int readW = width;
        int readH = height;
        if (nv12) {
            if (nv12Fbo == 0) {
                int[] t = createTarget(width / 4, height * 3 / 2);
                nv12Fbo = t[0];
                nv12Tex = t[1];
            }
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, nv12Fbo);
            converter.draw(direct ? srcTexId : scaleTex, width, height,
                    direct ? mainFb.height - 1 : -1, viewport);
            readFbo = nv12Fbo;
            readW = width / 4;
            readH = height * 3 / 2;
        }

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pboIds[writeIndex]);
        resetPackState();
        GL11.glReadPixels(0, 0, readW, readH, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, 0L);
        pboFences[writeIndex] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GL11.glFlush();
        writeIndex = (writeIndex + 1) % PBO_COUNT;
        pending++;

        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
    }

    /**
     * Captures a screenshot immediately using Minecraft's C-backed NativeImage.
     * Reuses a single daemon executor thread so spamming screenshots never creates thread bloat.
     */
    public void captureScreenshotNow(
            Minecraft client,
            int targetWidth,
            int targetHeight,
            Path outputFile,
            Runnable onSaved,
            Consumer<String> onError
    ) {
        RenderTarget mainFb = client.gameRenderer.mainRenderTarget();
        if (mainFb == null || mainFb.width <= 0 || mainFb.height <= 0) {
            if (onError != null) onError.accept("Framebuffer not ready for screenshot.");
            return;
        }
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevPackAlign = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        boolean scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissorWasEnabled) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        // Temporary target, so a screenshot never disturbs a running recording.
        int[] shot = createTarget(targetWidth, targetHeight);
        try {
            int blitFilter = (targetWidth == mainFb.width && targetHeight == mainFb.height)
                    ? GL11.GL_NEAREST : GL11.GL_LINEAR;
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            int mainFbFbo = resolveFramebufferId(mainFb);
            if (mainFbFbo == 0) {
                if (onError != null) onError.accept("Framebuffer not available for screenshot.");
                return;
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFbFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, shot[0]);
            GL30.glBlitFramebuffer(0, mainFb.height, mainFb.width, 0, 0, 0, targetWidth, targetHeight, GL11.GL_COLOR_BUFFER_BIT, blitFilter);
            final int byteSize = targetWidth * targetHeight * 4;
            final ByteBuffer pixels = MemoryUtil.memAlloc(byteSize);
            boolean handedOff = false;
            try {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, shot[0]);
                resetPackState();
                GL11.glReadPixels(0, 0, targetWidth, targetHeight, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
                pixels.position(0);
                pixels.limit(byteSize);
                final int w = targetWidth;
                final int h = targetHeight;
                SCREENSHOT_EXECUTOR.execute(() -> {
                    try {
                        PngWriter.writeRgbaPng(outputFile, w, h, pixels, true);
                        if (onSaved != null) client.execute(onSaved);
                    } catch (Exception e) {
                        if (onError != null) client.execute(() -> onError.accept("Screenshot save failed: " + e.getMessage()));
                    } finally {
                        MemoryUtil.memFree(pixels);
                    }
                });
                handedOff = true;
            } finally {
                if (!handedOff) MemoryUtil.memFree(pixels);
            }
        } catch (Throwable t) {
            if (onError != null) {
                onError.accept("Screenshot GL capture failed: " + t.getMessage());
            }
        } finally {
            if (prevPackAlign != 1) {
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, prevPackAlign);
            }
            if (scissorWasEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30.glDeleteFramebuffers(shot[0]);
            GL11.glDeleteTextures(shot[1]);
        }
    }

    public void cleanup() {
        discardPending();
        for (int i = 0; i < PBO_COUNT; i++) {
            if (pboIds[i] != 0) {
                GL15.glDeleteBuffers(pboIds[i]);
                pboIds[i] = 0;
            }
        }
        if (scaleFbo != 0) {
            GL30.glDeleteFramebuffers(scaleFbo);
            GL11.glDeleteTextures(scaleTex);
            scaleFbo = scaleTex = 0;
        }
        if (nv12Fbo != 0) {
            GL30.glDeleteFramebuffers(nv12Fbo);
            GL11.glDeleteTextures(nv12Tex);
            nv12Fbo = nv12Tex = 0;
        }
        if (readFbo != 0) { GL30.glDeleteFramebuffers(readFbo); readFbo = 0; readTexId = -1; }
        width = height = -1;
    }
}
