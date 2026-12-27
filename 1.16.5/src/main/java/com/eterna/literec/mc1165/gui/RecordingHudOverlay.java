package com.eterna.literec.mc1165.gui;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.system.OsFileOpener;
import com.eterna.literec.mc1165.Fabric1201PlatformBridge;
import com.eterna.literec.mc1165.LiteRecEntrypoint;
import com.eterna.literec.mc1165.theme.LiteRecThemeConfig;
import net.minecraft.client.Minecraft;
import com.eterna.literec.mc1165.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;

/**
 * 1) Compact REC pill: dot + timer in game; pause/stop buttons appear while a screen is open
 *    (drag it with the left mouse button; position persists in config)
 * 2) Software cursor inside the framebuffer when the cursor is unlocked in menus
 * 3) Main Menu clickable [Open] / [Open Folder] toast and error notifications
 *
 * Everything is batched with drawManaged(): without it every fill() is its own draw call.
 */
public final class RecordingHudOverlay {
    public static final int WIDGET_HEIGHT = 16;
    private static final int BTN_SIZE = 12;
    private static final int BTN_REL_Y = 2;
    private static final int BUTTONS_WIDTH = 30;

    private static volatile Path toastFile;
    private static volatile boolean toastIsVideo;
    private static volatile String toastError;
    private static volatile long toastExpireMs;
    private static volatile boolean hasActiveToast = false;

    private static boolean dragging = false;
    private static double dragOffsetX = 0.0;
    private static double dragOffsetY = 0.0;

    // Cached localized toast buttons
    private static String cachedLang = "";
    private static Component cachedOpenComp;
    private static Component cachedFolderComp;

    // Widget geometry, recomputed only when the timer text changes
    private static String measuredText = "";
    private static int measuredWidth = 0;

    /** Width of the pill without buttons. */
    private static int baseWidth(Minecraft client, String time) {
        if (!time.equals(measuredText)) {
            measuredText = time;
            measuredWidth = client.font.width(time);
        }
        return measuredWidth + 22;
    }

    public static int widgetWidth(Minecraft client, String time, boolean expanded) {
        return baseWidth(client, time) + (expanded ? BUTTONS_WIDTH : 0);
    }

    // Precomputed crisp cursor rows
    private static final int[][] CURSOR_ROWS = {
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

    private RecordingHudOverlay() {}

    public static void showSavedToast(Path file, boolean isVideo) {
        toastFile = file;
        toastIsVideo = isVideo;
        toastError = null;
        toastExpireMs = System.currentTimeMillis() + 9000L;
        hasActiveToast = true;
    }

    public static void showErrorToast(String message) {
        toastFile = null;
        toastError = message;
        toastExpireMs = System.currentTimeMillis() + 7000L;
        hasActiveToast = true;
    }

    private static void ensureLocalizedLabels(Minecraft client) {
        String lang = "en_us";
        try {
            if (client.getLanguageManager() != null) {
                String code = client.getLanguageManager().getSelected() != null ? client.getLanguageManager().getSelected().getCode() : "";
                if (code != null && !code.isEmpty()) lang = code;
            }
        } catch (Throwable ignored) {
        }
        if (lang.equals(cachedLang)) return;
        cachedLang = lang;
        cachedOpenComp = new TranslatableComponent("literec.notify.open_file");
        cachedFolderComp = new TranslatableComponent("literec.notify.open_folder");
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
        if (controller.getConfig().showRecordingHud && state != LiteRecController.RecordingState.IDLE) {
            return true;
        }
        if (!hasActiveToast) return false;
        if (System.currentTimeMillis() >= toastExpireMs) {
            hasActiveToast = false;
            return false;
        }
        return Minecraft.getInstance().player == null && (toastFile != null || toastError != null);
    }

    public static void renderBeforeCapture(GuiGraphics context) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (controller == null || bridge == null) return;
        if (controller.getState() == LiteRecController.RecordingState.RECORDING
                && controller.getConfig().captureCursorInMenus
                && bridge.isCursorUnlockedInGame()) {
            int mx = (int) Math.round(bridge.getMouseXScaled());
            int my = (int) Math.round(bridge.getMouseYScaled());
            context.drawManaged(() -> drawCrispCursor(context, mx, my));
        }
    }

    public static void renderOverlayAfterCapture(GuiGraphics context) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (controller == null || bridge == null) return;
        Minecraft client = Minecraft.getInstance();
        ensureLocalizedLabels(client);
        context.drawManaged(() -> renderContents(context, client, controller, bridge));
    }

    private static void renderContents(GuiGraphics context, Minecraft client,
                                       LiteRecController controller, Fabric1201PlatformBridge bridge) {
        LiteRecController.RecordingState state = controller.getState();
        LiteRecConfig cfg = controller.getConfig();
        LiteRecThemeConfig theme = LiteRecEntrypoint.getTheme();

        if (cfg.showRecordingHud && state != LiteRecController.RecordingState.IDLE && client.getWindow() != null) {
            String time = controller.getFormattedDuration();
            boolean expanded = client.screen != null && (state == LiteRecController.RecordingState.RECORDING
                    || state == LiteRecController.RecordingState.PAUSED);
            int width = widgetWidth(client, time, expanded);
            int wx = clampX(cfg.hudX, client.getWindow().getGuiScaledWidth(), width);
            int wy = clampY(cfg.hudY, client.getWindow().getGuiScaledHeight());
            boolean hovered = false;
            boolean hoveredPause = false;
            boolean hoveredStop = false;
            if (expanded) {
                double mx = bridge.getMouseXScaled();
                double my = bridge.getMouseYScaled();
                int bx = wx + baseWidth(client, time);
                hovered = isInside(mx, my, wx, wy, width, WIDGET_HEIGHT);
                hoveredPause = isInside(mx, my, bx, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE);
                hoveredStop = isInside(mx, my, bx + 14, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE);
            }
            renderWidget(context, client, theme, state, time, wx, wy, expanded,
                    dragging || hovered, hoveredPause, hoveredStop);
        }

        // Main Menu / non-world toast notification
        if (hasActiveToast && client.player == null && client.getWindow() != null) {
            if (System.currentTimeMillis() >= toastExpireMs) {
                hasActiveToast = false;
                return;
            }
            int screenW = client.getWindow().getGuiScaledWidth();
            int boxW = 256;
            int x = screenW - boxW - 10;
            int y = 10;
            if (toastError != null) {
                LiteRecConfigScreen.fillRounded(context, x, y, boxW, 34, 6, theme.argbHudBg, theme.argbHudRec);
                String err = toastError.length() > 40 ? toastError.substring(0, 37) + "..." : toastError;
                context.drawString(client.font, new TranslatableComponent("literec.notify.error", err), x + 8, y + 12, theme.argbHudRec);
            } else if (toastFile != null) {
                LiteRecConfigScreen.fillRounded(context, x, y, boxW, 44, 6, theme.argbHudBg, theme.argbHudBorder);
                String titleKey = toastIsVideo ? "literec.notify.video_saved" : "literec.notify.screenshot_saved";
                String name = toastFile.getFileName().toString();
                if (name.length() > 28) name = name.substring(0, 25) + "...";
                context.drawString(client.font, new TranslatableComponent(titleKey, name), x + 10, y + 8, theme.argbTextPrimary);
                Component openText = cachedOpenComp != null ? cachedOpenComp : new TranslatableComponent("literec.notify.open_file");
                Component folderText = cachedFolderComp != null ? cachedFolderComp : new TranslatableComponent("literec.notify.open_folder");
                context.drawString(client.font, openText, x + 10, y + 25, theme.argbAccent);
                context.drawString(client.font, folderText, x + 24 + client.font.width(openText), y + 25, theme.argbTextMuted);
            }
        }
    }

    /** Shared widget renderer reused by the preview in the settings screen. */
    public static void renderWidget(
            GuiGraphics context,
            Minecraft client,
            LiteRecThemeConfig theme,
            LiteRecController.RecordingState state,
            String time,
            int wx,
            int wy,
            boolean expanded,
            boolean highlightBorder,
            boolean hoveredPause,
            boolean hoveredStop
    ) {
        boolean recording = state == LiteRecController.RecordingState.RECORDING;
        boolean paused = state == LiteRecController.RecordingState.PAUSED;
        boolean busy = !recording && !paused;
        int width = widgetWidth(client, time, expanded);

        float gs = (float) Math.max(1.0, client.getWindow().getGuiScale());
        int line = Math.max(1, Math.round(gs * 0.6f));
        int px = Math.round(wx * gs);
        int py = Math.round(wy * gs);
        float cy = py + 8 * gs;

        SmoothShapes.begin(context, gs);
        SmoothShapes.box(context, px, py, Math.round(width * gs), Math.round(WIDGET_HEIGHT * gs), 8 * gs,
                theme.argbHudBg, highlightBorder ? theme.argbHudBorderHover : theme.argbHudBorder, line);

        if (busy) {
            // Starting / saving: three animated dots instead of text.
            int active = (int) ((System.currentTimeMillis() / 220L) % 3L);
            float left = px + (width / 2.0f - 6) * gs;
            for (int i = 0; i < 3; i++) {
                SmoothShapes.circle(context, left + i * 6 * gs, cy, 4 * gs,
                        i == active ? theme.argbHudSaving : theme.argbTextMuted);
            }
            SmoothShapes.end(context);
            return;
        }

        // Record dot with a soft breathing halo
        float pulse = theme.reducedMenuFx || paused ? 1.0f
                : 0.5f + 0.5f * (float) Math.sin((System.currentTimeMillis() % 1600L) / 1600.0 * Math.PI * 2.0);
        int dot = paused ? theme.argbHudPause : theme.argbHudRec;
        float cx = px + 9 * gs;
        SmoothShapes.circle(context, cx, cy, 10 * gs, SmoothShapes.alpha(dot, 0.10f + 0.18f * pulse));
        SmoothShapes.circle(context, cx, cy, 6 * gs, dot);

        int pX = wx + baseWidth(client, time);
        int y = wy + BTN_REL_Y;
        if (expanded) {
            int size = Math.round(BTN_SIZE * gs);
            int bx = Math.round(pX * gs);
            int sx = Math.round((pX + 14) * gs);
            int by = Math.round(y * gs);
            SmoothShapes.box(context, bx, by, size, size, size / 2.0f,
                    hoveredPause ? theme.argbBtnHover : theme.argbBtnBg,
                    hoveredPause ? theme.argbHudBorderHover : theme.argbHudBorder, line);
            if (paused) {
                SmoothShapes.playTriangle(context, bx + Math.round(4.2f * gs), by + Math.round(3 * gs),
                        Math.round(5 * gs), Math.round(6 * gs), theme.argbHudSaving);
            } else {
                int barW = Math.max(1, Math.round(1.6f * gs));
                int barH = Math.round(5.6f * gs);
                int top = by + (size - barH) / 2;
                SmoothShapes.roundRect(context, bx + size / 2 - barW - line, top, barW, barH, barW / 2.0f,
                        theme.argbTextPrimary);
                SmoothShapes.roundRect(context, bx + size / 2 + line, top, barW, barH, barW / 2.0f,
                        theme.argbTextPrimary);
            }
            SmoothShapes.box(context, sx, by, size, size, size / 2.0f,
                    hoveredStop ? theme.argbHudRec : theme.argbBtnBg,
                    hoveredStop ? 0xFFFFFFFF : theme.argbHudRec, line);
            int sq = Math.round(4.4f * gs);
            SmoothShapes.roundRect(context, sx + (size - sq) / 2, by + (size - sq) / 2, sq, sq, gs,
                    hoveredStop ? 0xFFFFFFFF : theme.argbHudRec);
        }
        SmoothShapes.clock(context, time, (wx + 16) * gs, (wy + 4.5f) * gs, gs,
                paused ? theme.argbTextMuted : theme.argbTextPrimary);
        SmoothShapes.end(context);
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
        String time = controller.getFormattedDuration();
        int width = widgetWidth(client, time, true);
        int wx = clampX(cfg.hudX, client.getWindow().getGuiScaledWidth(), width);
        int wy = clampY(cfg.hudY, client.getWindow().getGuiScaledHeight());
        int bx = wx + baseWidth(client, time);
        if (isInside(mouseX, mouseY, bx, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE)) {
            controller.togglePause();
            return true;
        }
        if (isInside(mouseX, mouseY, bx + 14, wy + BTN_REL_Y, BTN_SIZE, BTN_SIZE)) {
            controller.stopRecording();
            return true;
        }
        if (isInside(mouseX, mouseY, wx, wy, width, WIDGET_HEIGHT)) {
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
        cfg.hudX = clampX((int) Math.round(mouseX - dragOffsetX), scaledW,
                widgetWidth(client, controller.getFormattedDuration(), true));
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
        if (!hasActiveToast || toastFile == null || System.currentTimeMillis() >= toastExpireMs) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player != null || client.getWindow() == null) return false;
        int screenW = client.getWindow().getGuiScaledWidth();
        int boxW = 256;
        int x = screenW - boxW - 10;
        int y = 10;
        if (mouseX >= x && mouseX <= x + boxW && mouseY >= y + 18 && mouseY <= y + 44) {
            Component openText = cachedOpenComp != null ? cachedOpenComp : new TranslatableComponent("literec.notify.open_file");
            int openW = client.font.width(openText);
            if (mouseX <= x + 18 + openW) {
                OsFileOpener.openFile(toastFile);
            } else {
                OsFileOpener.openFolderAndSelect(toastFile);
            }
            toastExpireMs = 0L;
            hasActiveToast = false;
            return true;
        }
        return false;
    }

    private static int clampX(int x, int scaledW, int width) {
        return Math.max(4, Math.min(Math.max(4, scaledW - width - 4), x));
    }

    private static int clampY(int y, int scaledH) {
        return Math.max(4, Math.min(Math.max(4, scaledH - WIDGET_HEIGHT - 4), y));
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static void drawCrispCursor(GuiGraphics context, int x, int y) {
        for (int dy = 0; dy < CURSOR_ROWS.length; dy++) {
            int[] row = CURSOR_ROWS[dy];
            for (int dx = 0; dx < row.length; dx++) {
                int cell = row[dx];
                if (cell == 1) {
                    context.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, 0xFF000000);
                } else if (cell == 2) {
                    context.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, 0xFFFFFFFF);
                }
            }
        }
    }
}
