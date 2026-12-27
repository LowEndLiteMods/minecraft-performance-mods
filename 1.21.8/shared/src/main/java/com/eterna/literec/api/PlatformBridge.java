package com.eterna.literec.api;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.function.Consumer;

public interface PlatformBridge {
    Path getGameDir();

    Path getConfigDir();

    int getMonitorMaxWidth();

    int getMonitorMaxHeight();

    int getFramebufferWidth();

    int getFramebufferHeight();

    String getGpuVendor();

    String getGpuRenderer();

    int getCurrentClientFps();

    boolean isCursorUnlockedInGame();

    double getMouseXScaled();

    double getMouseYScaled();

    /** Allocates capture resources. True = frames are NV12, false = BGRA. */
    boolean prepareCapture(int width, int height);

    /** Non-blocking: starts copying the current picture. False when the GPU queue is full. */
    boolean queueFrame(long index);

    /** Non-blocking: fills the target with the oldest finished picture and returns its index, or -1. */
    long collectFrame(ByteBuffer target);

    void discardPendingFrames();

    int drainAudioPcm(byte[] target);

    void captureScreenshotNow(int width, int height, Path output, Runnable onSuccess, Consumer<String> onError);

    void notifyFileSaved(Path file, boolean isVideo);

    void notifyError(String message);

    void logInfo(String message);

    void logError(String message, Throwable error);
}
