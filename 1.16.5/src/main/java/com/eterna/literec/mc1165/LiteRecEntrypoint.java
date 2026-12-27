package com.eterna.literec.mc1165;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.config.ResolutionPreset;
import com.eterna.literec.mc1165.gui.LiteRecConfigScreen;
import com.eterna.literec.mc1165.theme.LiteRecThemeConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;

/**
 * Variant entrypoint for 1.20 / 1.20.1 (Mojang mappings, no Fabric API).
 * Integrates standalone LiteRecThemeConfig (colors + laptop eco options)
 * while keeping 100% compatibility with com.eterna.literec.core.*.
 */
public final class LiteRecEntrypoint {
    private static Fabric1201PlatformBridge bridge;
    private static LiteRecController controller;
    private static LiteRecThemeConfig theme;
    private static Path themePath;
    private static boolean startupNoticeDisplayed = false;
    private static boolean initialized = false;
    private static boolean wasActiveSession = false;

    private LiteRecEntrypoint() {}

    /** Invoked reflectively by com.eterna.literec.bootstrap.LiteRecBootstrap. */
    public static void init() {
        bridge = new Fabric1201PlatformBridge();
        controller = new LiteRecController(bridge);
        themePath = bridge.getConfigDir().resolve("literec").resolve("theme.json");
        theme = LiteRecThemeConfig.load(themePath);
        syncEcoSettings();
    }

    public static void syncEcoSettings() {
        if (bridge == null || theme == null) return;
                bridge.getAudioCapturer().applySettings(theme.zeroIdleAudioCache, theme.maxAudioCacheMb);
    }

    public static void saveTheme() {
        if (theme != null && themePath != null) {
            theme.save(themePath);
        }
    }

    public static void saveThemeIfDirty() {
        if (theme != null && themePath != null) {
            theme.saveIfDirty(themePath);
        }
    }

    /** Called at TAIL of Minecraft#tick(). */
    public static void onClientTick(Minecraft client) {
        if (controller == null || bridge == null) return;
        if (!initialized) {
            initialized = true;
            controller.initializeOnClientReady();
            syncEcoSettings();
        }

        LiteRecConfig cfg = controller.getConfig();
        LiteRecController.RecordingState state = controller.getState();
        boolean isRecording = state == LiteRecController.RecordingState.RECORDING;

        if (state != LiteRecController.RecordingState.IDLE) {
            wasActiveSession = true;
        } else if (wasActiveSession) {
            wasActiveSession = false;
            bridge.getAudioCapturer().setRecordingActive(false);
            if (theme != null && theme.autoReleaseGpuOnStop) {
                bridge.getPboCapturer().cleanup();
            }
        }

        // Skip idle audio ticks completely when nothing is recording or queued
        if (cfg.recordGameAudio && isRecording) {
            bridge.getAudioCapturer().tickCapture(true);
        } else if (bridge.getAudioCapturer().hasPendingState()) {
            bridge.getAudioCapturer().tickCapture(false);
        }

        if (!startupNoticeDisplayed && client.player != null) {
            startupNoticeDisplayed = true;
            ResolutionPreset clampedFrom = controller.consumeStartupClampedNotice();
            if (clampedFrom != null) {
                client.player.displayClientMessage(
                        new TranslatableComponent("literec.info.auto_clamped",
                                clampedFrom.label,
                                bridge.getMonitorMaxWidth(),
                                bridge.getMonitorMaxHeight(),
                                cfg.resolution.label).withStyle(ChatFormatting.YELLOW),
                        false
                );
            }
        }
    }

    /** Called at HEAD of Minecraft#close(). */
    public static void onClientStopping() {
        if (controller == null || bridge == null) return;
        controller.shutdown();
        saveThemeIfDirty();
        bridge.getAudioCapturer().clearCache();
        bridge.getPboCapturer().cleanup();
    }

    public static void handleGlobalKeyPress(int keyCode, int action) {
        if (action != GLFW.GLFW_PRESS || controller == null || bridge == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client.screen instanceof LiteRecConfigScreen) {
            LiteRecConfigScreen configScreen = (LiteRecConfigScreen) client.screen;
            if (configScreen.isListeningForKey() || configScreen.isTypingColorHex()) {
                return;
            }
        }
        if (client.screen != null && client.screen.getFocused() instanceof EditBox) {
            return;
        }
        LiteRecConfig cfg = controller.getConfig();
        if (keyCode == cfg.keyOpenSettings) {
            client.setScreen(new LiteRecConfigScreen(client.screen));
        } else if (keyCode == cfg.keyScreenshot) {
            controller.takeScreenshot();
        } else if (keyCode == cfg.keyStartStop) {
            controller.toggleStartStop();
        } else if (keyCode == cfg.keyPauseResume) {
            controller.togglePause();
        }
    }

    /** Kept for callers (config screen); hotkeys are dispatched via KeyboardMixin directly. */
    public static void syncMinecraftKeyBindings() {
    }

    public static Fabric1201PlatformBridge getBridge() {
        return bridge;
    }

    public static LiteRecController getController() {
        return controller;
    }

    public static LiteRecThemeConfig getTheme() {
        if (theme == null) {
            theme = new LiteRecThemeConfig();
        }
        return theme;
    }
}
