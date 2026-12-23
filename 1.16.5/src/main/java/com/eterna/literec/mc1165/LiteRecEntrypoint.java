package com.eterna.literec.mc1165;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.config.ResolutionPreset;
import com.eterna.literec.mc1165.gui.LiteRecConfigScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import org.lwjgl.glfw.GLFW;

/**
 * Variant entrypoint for 1.19.3 / 1.19.4 (Mojang mappings, no Fabric API).
 * Uses only Fabric Loader + own mixins:
 *  - ClientTickMixin -> onClientTick (replaces ClientTickEvents)
 *  - ClientStopMixin -> onClientStopping (replaces ClientLifecycleEvents)
 *  - KeyboardMixin -> handleGlobalKeyPress (replaces KeyBindingHelper)
 *  - ScreenMixin -> local click handling for /literec_open|folder (no command API needed)
 */
public final class LiteRecEntrypoint {

    private static Fabric1201PlatformBridge bridge;
    private static LiteRecController controller;
    private static boolean startupNoticeDisplayed = false;
    private static boolean initialized = false;

    private LiteRecEntrypoint() {}

    /** Invoked reflectively by com.eterna.literec.bootstrap.LiteRecBootstrap. */
    public static void init() {
        bridge = new Fabric1201PlatformBridge();
        controller = new LiteRecController(bridge);
    }

    /** Called at TAIL of Minecraft#tick(). */
    public static void onClientTick(Minecraft client) {
        if (controller == null || bridge == null) return;
        if (!initialized) {
            initialized = true;
            controller.initializeOnClientReady();
        }
        LiteRecConfig cfg = controller.getConfig();
        if (cfg.recordGameAudio) {
            boolean active = controller.getState() == LiteRecController.RecordingState.RECORDING;
            bridge.getAudioCapturer().tickCapture(active);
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
        if (controller.getState() == LiteRecController.RecordingState.RECORDING
                || controller.getState() == LiteRecController.RecordingState.PAUSED) {
            controller.stopRecording();
        }
        bridge.getPboCapturer().cleanup();
    }

    public static void handleGlobalKeyPress(int keyCode, int action) {
        if (action != GLFW.GLFW_PRESS || controller == null || bridge == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client.screen instanceof LiteRecConfigScreen && ((LiteRecConfigScreen) client.screen).isListeningForKey()) {
            return;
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
}
