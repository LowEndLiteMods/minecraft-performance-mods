package com.eterna.literec.mc2641.capture;

import com.eterna.literec.core.capture.PngWriter;
import java.lang.reflect.Method;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Maximum-performance OpenGL capture (1.21.5+ GPU abstraction):
 * - 3-slot asynchronous PBO ring (reads 2 full frames behind to prevent GPU/CPU pipeline stalls)
 * - GPU-side vertical flip during glBlitFramebuffer (eliminates FFmpeg CPU vflip)
 * - Native GPU BGRA pixel layout (avoids OpenGL driver RGBA swizzle overhead)
 * - PNG screenshots via own PngWriter (NativeImage lost downloadTexture/flipY in 1.21.5)
 */
public class AsyncPboCapturer {

    private static final int PBO_COUNT = 3;

    private int blitFbo = 0;
    private int blitColorTex = 0;
    private int readFbo = 0;
    private int readTexId = -1;
    private Class<?> cachedGlTextureClass;
    private Method cachedGlIdMethod;
    private final int[] pboIds = new int[PBO_COUNT];
    private int pboWriteIndex = 0;
    private int pboFramesQueued = 0;
    private int allocatedWidth = -1;
    private int allocatedHeight = -1;

    /**
     * Resolves the OpenGL FBO id backing the main render target's color texture.
     * In 1.21.5+ RenderTarget no longer exposes frameBufferId; GlTexture keeps a cached FBO.
     */
    private int resolveFramebufferId(RenderTarget target) {
        // 26.x: GlDevice is package-private, so instead of GlTexture.getFbo(dsa, depth)
        // we attach the target's color texture to our own read FBO (GlTexture.glId() is public).
        try {
            GpuTexture color = target.getColorTexture();
            // 26.4+: GlTexture is package-private; invoke its public glId() via cached reflection.
            int texId = resolveGlTextureId(color);
            if (texId > 0) {
                if (readFbo == 0) {
                    readFbo = GL30.glGenFramebuffers();
                }
                if (readTexId != texId) {
                    int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
                    GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                            GL11.GL_TEXTURE_2D, texId, 0);
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
                    readTexId = texId;
                }
                return readFbo;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private int resolveGlTextureId(GpuTexture color) {
        if (color == null || color.isClosed()) {
            return -1;
        }
        Class<?> cls = color.getClass();
        if (!"com.mojang.renderpearl.backend.opengl.GlTexture".equals(cls.getName())) {
            return -1;
        }
        try {
            if (cachedGlTextureClass != cls || cachedGlIdMethod == null) {
                Method m = cls.getMethod("glId");
                m.setAccessible(true);
                cachedGlTextureClass = cls;
                cachedGlIdMethod = m;
            }
            Object result = cachedGlIdMethod.invoke(color);
            return result instanceof Integer ? (Integer) result : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void ensureResources(int targetWidth, int targetHeight) {
        if (allocatedWidth == targetWidth && allocatedHeight == targetHeight && blitFbo != 0) {
            return;
        }
        cleanup();

        allocatedWidth = targetWidth;
        allocatedHeight = targetHeight;
        int byteSize = targetWidth * targetHeight * 4;

        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        blitColorTex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, blitColorTex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, targetWidth, targetHeight, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);

        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        blitFbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, blitFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, blitColorTex, 0);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);

        for (int i = 0; i < PBO_COUNT; i++) {
            pboIds[i] = GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pboIds[i]);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, byteSize, GL15.GL_STREAM_READ);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        pboWriteIndex = 0;
        pboFramesQueued = 0;
    }

    private static void resetPackState() {
        GL11.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, GL11.GL_FALSE);
        GL11.glPixelStorei(GL11.GL_PACK_LSB_FIRST, GL11.GL_FALSE);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
    }

    public boolean captureFrameBgra(Minecraft client, int targetWidth, int targetHeight, ByteBuffer destinationOffHeap) {
        RenderTarget mainFb = client.gameRenderer.mainRenderTarget();
        if (mainFb == null || mainFb.width <= 0 || mainFb.height <= 0) {
            return false;
        }

        ensureResources(targetWidth, targetHeight);

        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        boolean scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissorWasEnabled) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        boolean hasFrame = false;
        try {
            // GPU-side scale AND vertical Y-flip (srcY0=height -> srcY1=0) so FFmpeg skips CPU vflip
            int blitFilter = (targetWidth == mainFb.width && targetHeight == mainFb.height)
                    ? GL11.GL_NEAREST : GL11.GL_LINEAR;
            int mainFbFbo = resolveFramebufferId(mainFb);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFbFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitFbo);
            GL30.glBlitFramebuffer(
                    0, mainFb.height, mainFb.width, 0,
                    0, 0, targetWidth, targetHeight,
                    GL11.GL_COLOR_BUFFER_BIT, blitFilter
            );

            int writePbo = pboIds[pboWriteIndex];
            int readPbo = pboIds[(pboWriteIndex + 1) % PBO_COUNT];
            int byteSize = targetWidth * targetHeight * 4;

            // Async DMA read in native GPU BGRA layout
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, blitFbo);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, writePbo);
            resetPackState();
            GL11.glReadPixels(0, 0, targetWidth, targetHeight, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, 0L);

            if (pboFramesQueued >= PBO_COUNT - 1) {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, readPbo);
                ByteBuffer mapped = GL30.glMapBufferRange(
                        GL21.GL_PIXEL_PACK_BUFFER, 0, byteSize, GL30.GL_MAP_READ_BIT);
                if (mapped != null) {
                    destinationOffHeap.clear();
                    int copyBytes = Math.min(destinationOffHeap.remaining(), mapped.remaining());
                    MemoryUtil.memCopy(MemoryUtil.memAddress(mapped), MemoryUtil.memAddress(destinationOffHeap), copyBytes);
                    destinationOffHeap.position(0);
                    destinationOffHeap.limit(copyBytes);
                    GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
                    hasFrame = true;
                }
            } else {
                pboFramesQueued++;
            }
        } finally {
            if (scissorWasEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        }

        pboWriteIndex = (pboWriteIndex + 1) % PBO_COUNT;
        return hasFrame;
    }

    /**
     * Captures a screenshot immediately from the currently rendered frame.
     * GPU blits+flips into our FBO at the target size, reads BGRA pixels and encodes PNG
     * on a background thread with PngWriter (no NativeImage dependency).
     * Must be invoked on the render thread inside GameRendererMixin.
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

        ensureResources(targetWidth, targetHeight);

        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissorWasEnabled) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            int mainFbFbo = resolveFramebufferId(mainFb);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFbFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitFbo);
            // GPU-side scale + Y-flip: readback rows are already top-down
            GL30.glBlitFramebuffer(
                    0, mainFb.height, mainFb.width, 0,
                    0, 0, targetWidth, targetHeight,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR
            );

            final int byteSize = targetWidth * targetHeight * 4;
            final ByteBuffer pixels = MemoryUtil.memAlloc(byteSize);
            boolean handedOff = false;
            try {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, blitFbo);
                resetPackState();
                GL11.glReadPixels(0, 0, targetWidth, targetHeight, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
                pixels.position(0);
                pixels.limit(byteSize);

                final int w = targetWidth;
                final int h = targetHeight;
                new Thread(() -> {
                    try {
                        PngWriter.writeRgbaPng(outputFile, w, h, pixels, true);
                        if (onSaved != null) {
                            client.execute(onSaved);
                        }
                    } catch (Exception e) {
                        if (onError != null) {
                            client.execute(() -> onError.accept("Screenshot save failed: " + e.getMessage()));
                        }
                    } finally {
                        MemoryUtil.memFree(pixels);
                    }
                }, "LiteRec-ScreenshotWrite").start();
                handedOff = true;
            } finally {
                if (!handedOff) {
                    MemoryUtil.memFree(pixels);
                }
            }
        } catch (Throwable t) {
            if (onError != null) {
                onError.accept("Screenshot GL capture failed: " + t.getMessage());
            }
        } finally {
            if (scissorWasEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        }
    }

    public void cleanup() {
        if (blitFbo != 0) {
            GL30.glDeleteFramebuffers(blitFbo);
            blitFbo = 0;
        }
        if (readFbo != 0) {
            GL30.glDeleteFramebuffers(readFbo);
            readFbo = 0;
            readTexId = -1;
        }
        if (blitColorTex != 0) {
            GL11.glDeleteTextures(blitColorTex);
            blitColorTex = 0;
        }
        for (int i = 0; i < PBO_COUNT; i++) {
            if (pboIds[i] != 0) {
                GL15.glDeleteBuffers(pboIds[i]);
                pboIds[i] = 0;
            }
        }
        pboFramesQueued = 0;
        pboWriteIndex = 0;
    }
}
