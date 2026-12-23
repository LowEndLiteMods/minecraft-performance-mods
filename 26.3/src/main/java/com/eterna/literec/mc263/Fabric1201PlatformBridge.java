package com.eterna.literec.mc263;

import com.eterna.literec.api.PlatformBridge;
import com.eterna.literec.core.system.OsFileOpener;
import com.eterna.literec.mc263.capture.AsyncPboCapturer;
import com.eterna.literec.mc263.capture.OpenAlAudioCapturer;
import com.eterna.literec.mc263.gui.RecordingHudOverlay;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import com.mojang.blaze3d.platform.Monitor;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class Fabric1201PlatformBridge implements PlatformBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger("LiteRec-v1");

    private final AsyncPboCapturer pboCapturer = new AsyncPboCapturer();
    private final OpenAlAudioCapturer audioCapturer = new OpenAlAudioCapturer();
    private final Map<Integer, Path> savedFilesById = new ConcurrentHashMap<>();
    private final AtomicInteger nextFileId = new AtomicInteger(1);

    private String cachedGpuVendor = "";
    private String cachedGpuRenderer = "";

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
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() != null) {
            Monitor monitor = client.getWindow().findBestMonitor();
            if (monitor != null) {
                if (monitor.currentMode() != null && monitor.currentMode().getWidth() > 0) {
                    return monitor.currentMode().getWidth();
                }
                if (monitor.w() > 0) {
                    return monitor.w();
                }
            }
        }
        return client.getWindow() != null ? client.getWindow().getWidth() : 1920;
    }

    @Override
    public int getMonitorMaxHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client.getWindow() != null) {
            Monitor monitor = client.getWindow().findBestMonitor();
            if (monitor != null) {
                if (monitor.currentMode() != null && monitor.currentMode().getHeight() > 0) {
                    return monitor.currentMode().getHeight();
                }
                if (monitor.h() > 0) {
                    return monitor.h();
                }
            }
        }
        return client.getWindow() != null ? client.getWindow().getHeight() : 1080;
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

    @Override
    public int getCurrentClientFps() {
        return Minecraft.getInstance().getFps();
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
    public boolean captureFrameBgra(int targetWidth, int targetHeight, ByteBuffer destinationOffHeap) {
        return pboCapturer.captureFrameBgra(Minecraft.getInstance(), targetWidth, targetHeight, destinationOffHeap);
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

        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) {
                String key = isVideo ? "literec.notify.video_saved" : "literec.notify.screenshot_saved";
                MutableComponent msg = Component.translatable(key, file.getFileName().toString())
                        .withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(" "))
                        .append(Component.translatable("literec.notify.open_file")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.GREEN)
                                        .withBold(true)
                                        .withClickEvent(new ClickEvent.RunCommand("/literec_open " + id))
                                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(file.toString())))))
                        .append(Component.literal(" "))
                        .append(Component.translatable("literec.notify.open_folder")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.AQUA)
                                        .withBold(true)
                                        .withClickEvent(new ClickEvent.RunCommand("/literec_folder " + id))
                                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(file.getParent().toString())))));
                client.player.sendSystemMessage(msg);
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
                client.player.sendSystemMessage(
                        Component.translatable("literec.notify.error", message).withStyle(ChatFormatting.RED)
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
