package com.eterna.literec.mc1165.capture;

import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Maximum-performance OpenGL capture:
 * - 3-slot asynchronous PBO ring (reads 2 full frames behind to prevent GPU/CPU pipeline stalls)
 * - GPU-side vertical flip during glBlitFramebuffer (eliminates FFmpeg CPU vflip)
 * - Native GPU BGRA pixel layout (avoids OpenGL driver RGBA swizzle overhead)
 * - NativeImage C-backed PNG screenshots captured directly inside the active frame
 */
public class AsyncPboCapturer {

    private static final int PBO_COUNT = 3;

    private int blitFbo = 0;
    private int blitColorTex = 0;
    private final int[] pboIds = new int[PBO_COUNT];
    private int pboWriteIndex = 0;
    private int pboFramesQueued = 0;
    private int allocatedWidth = -1;
    private int allocatedHeight = -1;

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
        RenderTarget mainFb = client.getMainRenderTarget();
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
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFb.frameBufferId);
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
     * Captures a screenshot immediately from the currently rendered frame using Minecraft's NativeImage.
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
        RenderTarget mainFb = client.getMainRenderTarget();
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
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFb.frameBufferId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitFbo);
            GL30.glBlitFramebuffer(
                    0, 0, mainFb.width, mainFb.height,
                    0, 0, targetWidth, targetHeight,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR
            );

            NativeImage image = new NativeImage(NativeImage.Format.RGBA, targetWidth, targetHeight, false);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, blitColorTex);
            resetPackState();
            image.downloadTexture(0, false);
            image.flipY();

            new Thread(() -> {
                try (NativeImage resource = image) {
                    Files.createDirectories(outputFile.getParent());
                    image.writeToFile(outputFile);
                    if (onSaved != null) {
                        client.execute(onSaved);
                    }
                } catch (Exception e) {
                    if (onError != null) {
                        client.execute(() -> onError.accept("Screenshot save failed: " + e.getMessage()));
                    }
                }
            }, "LiteRec-ScreenshotWrite").start();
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
