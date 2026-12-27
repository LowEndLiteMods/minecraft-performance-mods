package com.eterna.literec.mc1165;

import com.eterna.literec.api.PlatformBridge;
import com.eterna.literec.core.system.OsFileOpener;
import com.eterna.literec.mc1165.capture.AsyncPboCapturer;
import com.eterna.literec.mc1165.capture.OpenAlAudioCapturer;
import com.eterna.literec.mc1165.gui.RecordingHudOverlay;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL11;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class Fabric1201PlatformBridge implements PlatformBridge {
    private static final Logger LOGGER = LogManager.getLogger("LiteRec-v2");
    private static final int MAX_SAVED_FILE_ENTRIES = 128;
    private static final long MONITOR_CACHE_TTL_NS = 5_000_000_000L;

    private final AsyncPboCapturer pboCapturer = new AsyncPboCapturer();
    private final OpenAlAudioCapturer audioCapturer = new OpenAlAudioCapturer();
    private final Map<Integer, Path> savedFilesById = new ConcurrentHashMap<>();
    private final AtomicInteger nextFileId = new AtomicInteger(1);

    private String cachedGpuVendor = "";
    private String cachedGpuRenderer = "";
    private int cachedMonitorW = 1920;
    private int cachedMonitorH = 1080;
    private long monitorCacheExpireNs = 0L;

    public AsyncPboCapturer getPboCapturer() {
        return pboCapturer;
    }

    public OpenAlAudioCapturer getAudioCapturer() {
        return audioCapturer;
    }

    public boolean handleClientClickCommand(String commandValue) {
        if (commandValue == null) return false;
        if (commandValue.startsWith("/literec_open ")) {
            try {
                int id = Integer.parseInt(commandValue.substring("/literec_open ".length()).trim());
                Path file = savedFilesById.get(id);
                if (file != null) {
                    OsFileOpener.openFile(file);
                }
                return true;
            } catch (NumberFormatException ignored) {
            }
        } else if (commandValue.startsWith("/literec_folder ")) {
            try {
                int id = Integer.parseInt(commandValue.substring("/literec_folder ".length()).trim());
                Path file = savedFilesById.get(id);
                if (file != null) {
                    OsFileOpener.openFolderAndSelect(file);
                }
                return true;
            } catch (NumberFormatException ignored) {
            }
        }
        return false;
    }

    public Path getSavedFileById(int id) {
        return savedFilesById.get(id);
    }

    private void refreshMonitorCacheIfNeeded() {
        long now = System.nanoTime();
        if (now < monitorCacheExpireNs && cachedMonitorW > 0 && cachedMonitorH > 0) {
            return;
        }
        monitorCacheExpireNs = now + MONITOR_CACHE_TTL_NS;
        try {
            long monitor = GLFW.glfwGetPrimaryMonitor();
            if (monitor != 0L) {
                GLFWVidMode mode = GLFW.glfwGetVideoMode(monitor);
                if (mode != null && mode.width() > 0 && mode.height() > 0) {
                    cachedMonitorW = mode.width();
                    cachedMonitorH = mode.height();
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() != null) {
            cachedMonitorW = Math.max(1, client.getWindow().getWidth());
            cachedMonitorH = Math.max(1, client.getWindow().getHeight());
        }
    }

    @Override
    public Path getGameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    @Override
    public Path getConfigDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public int getMonitorMaxWidth() {
        refreshMonitorCacheIfNeeded();
        return cachedMonitorW;
    }

    @Override
    public int getMonitorMaxHeight() {
        refreshMonitorCacheIfNeeded();
        return cachedMonitorH;
    }

    @Override
    public int getFramebufferWidth() {
        Minecraft client = Minecraft.getInstance();
        return client.getWindow() != null ? client.getWindow().getWidth() : 1920;
    }

    @Override
    public int getFramebufferHeight() {
        Minecraft client = Minecraft.getInstance();
        return client.getWindow() != null ? client.getWindow().getHeight() : 1080;
    }

    @Override
    public String getGpuVendor() {
        if (cachedGpuVendor.isEmpty()) {
            try {
                String v = GL11.glGetString(GL11.GL_VENDOR);
                if (v != null) cachedGpuVendor = v;
            } catch (Throwable ignored) {
            }
        }
        return cachedGpuVendor;
    }

    @Override
    public String getGpuRenderer() {
        if (cachedGpuRenderer.isEmpty()) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                if (r != null) cachedGpuRenderer = r;
            } catch (Throwable ignored) {
            }
        }
        return cachedGpuRenderer;
    }

    private volatile int measuredFps = 60;
    private int frameCounter = 0;
    private long fpsWindowStartNs = System.nanoTime();
    public void onFrameRendered() {
        frameCounter++;
        long now = System.nanoTime();
        long elapsed = now - fpsWindowStartNs;
        if (elapsed >= 500_000_000L) {
            measuredFps = (int) Math.max(1L, Math.round(frameCounter * 1_000_000_000.0 / elapsed));
            frameCounter = 0;
            fpsWindowStartNs = now;
        }
    }
    @Override
    public int getCurrentClientFps() {
        return measuredFps;
    }

    @Override
    public boolean isCursorUnlockedInGame() {
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() == null) return false;
        return !client.mouseHandler.isMouseGrabbed();
    }

    @Override
    public double getMouseXScaled() {
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() == null) return 0;
        double scale = client.getWindow().getGuiScale();
        return scale > 0 ? client.mouseHandler.xpos() / scale : client.mouseHandler.xpos();
    }

    @Override
    public double getMouseYScaled() {
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() == null) return 0;
        double scale = client.getWindow().getGuiScale();
        return scale > 0 ? client.mouseHandler.ypos() / scale : client.mouseHandler.ypos();
    }

    @Override
    public boolean prepareCapture(int width, int height) {
        return pboCapturer.prepare(width, height);
    }

    @Override
    public boolean queueFrame(long index) {
        return pboCapturer.queueFrame(Minecraft.getInstance(), index);
    }

    @Override
    public long collectFrame(ByteBuffer target) {
        return pboCapturer.collectFrame(target);
    }

    @Override
    public void discardPendingFrames() {
        pboCapturer.discardPending();
    }

    @Override
    public int drainAudioPcm(byte[] outBuffer) {
        return audioCapturer.drain(outBuffer);
    }

    @Override
    public void captureScreenshotNow(int targetWidth, int targetHeight, Path outputFile, Runnable onSaved, Consumer<String> onError) {
        pboCapturer.captureScreenshotNow(Minecraft.getInstance(), targetWidth, targetHeight, outputFile, onSaved, onError);
    }

    @Override
    public void notifyFileSaved(Path file, boolean isVideo) {
        int id = nextFileId.getAndIncrement();
        savedFilesById.put(id, file);
        int oldestToRemove = id - MAX_SAVED_FILE_ENTRIES;
        if (oldestToRemove > 0) {
            savedFilesById.remove(oldestToRemove);
        }
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) {
                String key = isVideo ? "literec.notify.video_saved" : "literec.notify.screenshot_saved";
                MutableComponent msg = new TranslatableComponent(key, file.getFileName().toString())
                        .withStyle(ChatFormatting.GRAY)
                        .append(new TextComponent(" "))
                        .append(new TranslatableComponent("literec.notify.open_file")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.GREEN)
                                        .withBold(true)
                                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/literec_open " + id))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new TextComponent(file.toString())))))
                        .append(new TextComponent(" "))
                        .append(new TranslatableComponent("literec.notify.open_folder")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.AQUA)
                                        .withBold(true)
                                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/literec_folder " + id))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new TextComponent(file.getParent().toString())))));
                client.player.displayClientMessage(msg, false);
            } else {
                RecordingHudOverlay.showSavedToast(file, isVideo);
            }
        });
    }

    @Override
    public void notifyError(String message) {
        LOGGER.error("[LiteRec] {}", message);
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) {
                client.player.displayClientMessage(
                        new TranslatableComponent("literec.notify.error", message).withStyle(ChatFormatting.RED),
                        false
                );
            } else {
                RecordingHudOverlay.showErrorToast(message);
            }
        });
    }

    @Override
    public void logInfo(String message) {
        LOGGER.info(message);
    }

    @Override
    public void logError(String message, Throwable error) {
        LOGGER.error(message, error);
    }
}
