package com.eterna.literec.mc1165.gui;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.system.OsFileOpener;
import com.eterna.literec.mc1165.Fabric1201PlatformBridge;
import com.eterna.literec.mc1165.LiteRecEntrypoint;
import net.minecraft.client.Minecraft;
import com.eterna.literec.mc1165.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.network.chat.TextComponent;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;

/**
 * Renders and handles interaction for:
 * 1) Sleek rounded obsidian Floating REC Widget with timer, Pause/Resume button, and Stop button
 *    (draggable via Left Mouse Button when Chat or any Screen is open; position persists in config)
 * 2) Clean software cursor inside framebuffer when cursor is unlocked in menus/inventories
 * 3) Main Menu clickable [Open] / [Open Folder] toast and error notifications
 */
public final class RecordingHudOverlay {

    public static final int WIDGET_WIDTH = 164;
    public static final int WIDGET_HEIGHT = 32;

    private static final int PAUSE_BTN_REL_X = 112;
    private static final int STOP_BTN_REL_X = 136;
    private static final int BTN_REL_Y = 6;
    private static final int BTN_SIZE = 20;

    private static volatile Path toastFile;
    private static volatile boolean toastIsVideo;
    private static volatile String toastError;
    private static volatile long toastExpireMs;

    private static boolean dragging = false;
    private static double dragOffsetX = 0.0;
    private static double dragOffsetY = 0.0;

    private RecordingHudOverlay() {}

    public static void showSavedToast(Path file, boolean isVideo) {
        toastFile = file;
        toastIsVideo = isVideo;
        toastError = null;
        toastExpireMs = System.currentTimeMillis() + 9000L;
    }

    public static void showErrorToast(String message) {
        toastFile = null;
        toastError = message;
        toastExpireMs = System.currentTimeMillis() + 7000L;
    }

    public static boolean needsPreRender() {
        LiteRecController controller = LiteRecEntrypoint.getController();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (controller == null || bridge == null) return false;
        return controller.getState() == LiteRecController.RecordingState.RECORDING
                && controller.getConfig().captureCursorInMenus
                && bridge.isCursorUnlockedInGame();
    }

    public static boolean needsPostRender() {
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null) return false;
        LiteRecController.RecordingState state = controller.getState();
        boolean hud = controller.getConfig().showRecordingHud && (
                state == LiteRecController.RecordingState.RECORDING
                        || state == LiteRecController.RecordingState.PAUSED
                        || state == LiteRecController.RecordingState.SAVING
        );
        if (hud) return true;
        Minecraft client = Minecraft.getInstance();
        return client.player == null && System.currentTimeMillis() < toastExpireMs && (toastFile != null || toastError != null);
    }

    public static void renderBeforeCapture(GuiGraphics context) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (controller == null || bridge == null) return;

        LiteRecController.RecordingState state = controller.getState();

        if (state == LiteRecController.RecordingState.RECORDING
                && controller.getConfig().captureCursorInMenus
                && bridge.isCursorUnlockedInGame()) {
            int mx = (int) Math.round(bridge.getMouseXScaled());
            int my = (int) Math.round(bridge.getMouseYScaled());
            drawCrispCursor(context, mx, my);
        }
    }

    public static void renderOverlayAfterCapture(GuiGraphics context) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (controller == null || bridge == null) return;

        Minecraft client = Minecraft.getInstance();
        LiteRecController.RecordingState state = controller.getState();
        LiteRecConfig cfg = controller.getConfig();

        boolean widgetVisible = cfg.showRecordingHud && (
                state == LiteRecController.RecordingState.RECORDING
                        || state == LiteRecController.RecordingState.PAUSED
                        || state == LiteRecController.RecordingState.SAVING
        );

        if (widgetVisible && client.getWindow() != null) {
            int scaledW = client.getWindow().getGuiScaledWidth();
            int scaledH = client.getWindow().getGuiScaledHeight();
            int wx = clampX(cfg.hudX, scaledW);
            int wy = clampY(cfg.hudY, scaledH);

            double mx = bridge.getMouseXScaled();
            double my = bridge.getMouseYScaled();
            boolean screenOpen = client.screen != null;
            boolean hoveredWidget = screenOpen && isInside(mx, my, wx, wy, WIDGET_WIDTH, WIDGET_HEIGHT);
            boolean hoveredPause = screenOpen && isInside(mx, my, wx + PAUSE_BTN_REL_X, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE);
            boolean hoveredStop = screenOpen && isInside(mx, my, wx + STOP_BTN_REL_X, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE);

            int accentColor = state == LiteRecController.RecordingState.RECORDING ? 0xFFEF4444
                    : state == LiteRecController.RecordingState.PAUSED ? 0xFFF59E0B : 0xFF4ADE80;
            int borderColor = (dragging || hoveredWidget) ? 0xFF4A4A58 : 0xFF282832;

            // Sleek rounded obsidian card matching LiteRec Studio theme
            LiteRecConfigScreen.fillRounded(context, wx, wy, WIDGET_WIDTH, WIDGET_HEIGHT, 6, 0xEE141418, borderColor);

            // Pulsing REC dot
            boolean pulseOn = state != LiteRecController.RecordingState.RECORDING
                    || ((System.currentTimeMillis() / 500L) % 2L == 0L);
            context.fill(wx + 9, wy + 7, wx + 15, wy + 13, pulseOn ? accentColor : 0x55EF4444);

            // Timer / status text
            String primaryText = state == LiteRecController.RecordingState.SAVING
                    ? new TranslatableComponent("literec.hud.saving").getString()
                    : controller.getFormattedDuration();
            context.drawString(client.font, new TextComponent(primaryText), wx + 19, wy + 6, 0xFFFFFFFF);

            // Sub-line (quality + fps or drag hint)
            String subLine;
            int subColor = 0xFF8A8A96;
            if (dragging || (hoveredWidget && !hoveredPause && !hoveredStop)) {
                subLine = new TranslatableComponent("literec.hud.drag_hint").getString();
                subColor = 0xFFD4D4D8;
            } else {
                String stateLabel = new TranslatableComponent(
                        state == LiteRecController.RecordingState.PAUSED ? "literec.hud.paused" : "literec.hud.recording"
                ).getString();
                subLine = stateLabel + " · " + controller.getActivePreset().label + "·" + controller.getEffectiveFps();
            }
            context.pose().pushPose();
            context.pose().translate(wx + 9.0f, wy + 19.0f, 0.0f);
            context.pose().scale(0.80f, 0.80f, 1.0f);
            context.drawString(client.font, new TextComponent(subLine), 0, 0, subColor);
            context.pose().popPose();

            if (state != LiteRecController.RecordingState.SAVING) {
                int pX = wx + PAUSE_BTN_REL_X;
                int pY = wy + BTN_REL_Y;
                LiteRecConfigScreen.fillRounded(context, pX, pY, BTN_SIZE, BTN_SIZE, 5,
                        hoveredPause ? 0xFF282832 : 0xFF1C1C23,
                        hoveredPause ? 0xFF4A4A58 : 0xFF2C2C36);

                if (state == LiteRecController.RecordingState.PAUSED) {
                    context.fill(pX + 7, pY + 5, pX + 9, pY + 15, 0xFF4ADE80);
                    context.fill(pX + 9, pY + 6, pX + 11, pY + 14, 0xFF4ADE80);
                    context.fill(pX + 11, pY + 7, pX + 13, pY + 13, 0xFF4ADE80);
                    context.fill(pX + 13, pY + 9, pX + 15, pY + 11, 0xFF4ADE80);
                } else {
                    context.fill(pX + 6, pY + 5, pX + 8, pY + 15, 0xFFE4E4E7);
                    context.fill(pX + 12, pY + 5, pX + 14, pY + 15, 0xFFE4E4E7);
                }

                int sX = wx + STOP_BTN_REL_X;
                int sY = wy + BTN_REL_Y;
                LiteRecConfigScreen.fillRounded(context, sX, sY, BTN_SIZE, BTN_SIZE, 5,
                        hoveredStop ? 0xFFDC2626 : 0xFF991B1B,
                        hoveredStop ? 0xFFFCA5A5 : 0xFFEF4444);
                context.fill(sX + 6, sY + 6, sX + 14, sY + 14, 0xFFFFFFFF);
            }
        }

        // Main Menu / non-world toast notification
        if (System.currentTimeMillis() < toastExpireMs && client.player == null && client.getWindow() != null) {
            int screenW = client.getWindow().getGuiScaledWidth();
            int boxW = 256;
            int x = screenW - boxW - 10;
            int y = 10;

            if (toastError != null) {
                LiteRecConfigScreen.fillRounded(context, x, y, boxW, 34, 6, 0xEE151519, 0xFFEF4444);
                String err = toastError.length() > 40 ? toastError.substring(0, 37) + "..." : toastError;
                context.drawString(client.font, new TranslatableComponent("literec.notify.error", err), x + 8, y + 12, 0xFFFCA5A5);
            } else if (toastFile != null) {
                LiteRecConfigScreen.fillRounded(context, x, y, boxW, 44, 6, 0xEE151519, 0xFF282832);
                String titleKey = toastIsVideo ? "literec.notify.video_saved" : "literec.notify.screenshot_saved";
                String name = toastFile.getFileName().toString();
                if (name.length() > 28) name = name.substring(0, 25) + "...";
                context.drawString(client.font, new TranslatableComponent(titleKey, name), x + 10, y + 8, 0xFFF8FAFC);

                Component openText = new TranslatableComponent("literec.notify.open_file");
                Component folderText = new TranslatableComponent("literec.notify.open_folder");
                context.drawString(client.font, openText, x + 10, y + 25, 0xFF4ADE80);
                context.drawString(client.font, folderText, x + 24 + client.font.width(openText), y + 25, 0xFFD4D4D8);
            }
        }
    }

    public static boolean handleMouseDown(double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (handleToastClick(mouseX, mouseY)) {
            return true;
        }

        LiteRecController controller = LiteRecEntrypoint.getController();
        Minecraft client = Minecraft.getInstance();
        if (controller == null || client.screen == null || client.getWindow() == null) {
            return false;
        }

        LiteRecConfig cfg = controller.getConfig();
        LiteRecController.RecordingState state = controller.getState();
        if (!cfg.showRecordingHud || (state != LiteRecController.RecordingState.RECORDING
                && state != LiteRecController.RecordingState.PAUSED)) {
            return false;
        }

        int scaledW = client.getWindow().getGuiScaledWidth();
        int scaledH = client.getWindow().getGuiScaledHeight();
        int wx = clampX(cfg.hudX, scaledW);
        int wy = clampY(cfg.hudY, scaledH);

        if (isInside(mouseX, mouseY, wx + PAUSE_BTN_REL_X, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE)) {
            controller.togglePause();
            return true;
        }
        if (isInside(mouseX, mouseY, wx + STOP_BTN_REL_X, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE)) {
            controller.stopRecording();
            return true;
        }
        if (isInside(mouseX, mouseY, wx, wy, WIDGET_WIDTH, WIDGET_HEIGHT)) {
            dragging = true;
            dragOffsetX = mouseX - wx;
            dragOffsetY = mouseY - wy;
            return true;
        }
        return false;
    }

    public static void handleMouseMove(double mouseX, double mouseY) {
        if (!dragging) return;
        LiteRecController controller = LiteRecEntrypoint.getController();
        Minecraft client = Minecraft.getInstance();
        if (controller == null || client.getWindow() == null) {
            dragging = false;
            return;
        }
        int scaledW = client.getWindow().getGuiScaledWidth();
        int scaledH = client.getWindow().getGuiScaledHeight();
        LiteRecConfig cfg = controller.getConfig();
        cfg.hudX = clampX((int) Math.round(mouseX - dragOffsetX), scaledW);
        cfg.hudY = clampY((int) Math.round(mouseY - dragOffsetY), scaledH);
    }

    public static boolean handleMouseUp(int button) {
        if (dragging && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            dragging = false;
            LiteRecController controller = LiteRecEntrypoint.getController();
            if (controller != null) {
                controller.saveConfig();
            }
            return true;
        }
        return false;
    }

    private static boolean handleToastClick(double mouseX, double mouseY) {
        if (toastFile == null || System.currentTimeMillis() >= toastExpireMs) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player != null || client.getWindow() == null) return false;

        int screenW = client.getWindow().getGuiScaledWidth();
        int boxW = 256;
        int x = screenW - boxW - 10;
        int y = 10;

        if (mouseX >= x && mouseX <= x + boxW && mouseY >= y + 18 && mouseY <= y + 44) {
            Component openText = new TranslatableComponent("literec.notify.open_file");
            int openW = client.font.width(openText);
            if (mouseX <= x + 18 + openW) {
                OsFileOpener.openFile(toastFile);
            } else {
                OsFileOpener.openFolderAndSelect(toastFile);
            }
            toastExpireMs = 0L;
            return true;
        }
        return false;
    }

    private static int clampX(int x, int scaledW) {
        return Math.max(4, Math.min(Math.max(4, scaledW - WIDGET_WIDTH - 4), x));
    }

    private static int clampY(int y, int scaledH) {
        return Math.max(4, Math.min(Math.max(4, scaledH - WIDGET_HEIGHT - 4), y));
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static void drawCrispCursor(GuiGraphics context, int x, int y) {
        int[][] rows = {
                {1, 0, 0, 0, 0, 0, 0},
                {1, 1, 0, 0, 0, 0, 0},
                {1, 2, 1, 0, 0, 0, 0},
                {1, 2, 2, 1, 0, 0, 0},
                {1, 2, 2, 2, 1, 0, 0},
                {1, 2, 2, 2, 2, 1, 0},
                {1, 2, 2, 2, 2, 2, 1},
                {1, 2, 2, 1, 1, 1, 0},
                {1, 2, 1, 0, 0, 0, 0},
                {1, 1, 0, 0, 0, 0, 0}
        };
        for (int dy = 0; dy < rows.length; dy++) {
            for (int dx = 0; dx < rows[dy].length; dx++) {
                int cell = rows[dy][dx];
                if (cell == 1) {
                    context.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, 0xFF000000);
                } else if (cell == 2) {
                    context.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, 0xFFFFFFFF);
                }
            }
        }
    }
}
