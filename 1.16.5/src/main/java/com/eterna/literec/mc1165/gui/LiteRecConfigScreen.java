package com.eterna.literec.mc1165.gui;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.core.config.LiteRecConfig;
import com.eterna.literec.core.config.ResolutionPreset;
import com.eterna.literec.core.ffmpeg.FFmpegDownloader;
import com.eterna.literec.core.system.HardwareAnalyzer;
import com.eterna.literec.core.system.OsFileOpener;
import com.eterna.literec.mc1165.Fabric1201PlatformBridge;
import com.eterna.literec.mc1165.LiteRecEntrypoint;
import net.minecraft.world.level.block.Blocks;
import com.mojang.blaze3d.vertex.PoseStack;
import com.eterna.literec.mc1165.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.network.chat.TextComponent;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Modern dark-obsidian studio settings screen modeled cleanly after the user's design:
 * - Rounded header card with 3D Grass Block emblem, quick gear/close buttons, and monitor badge
 * - 3 rounded pill tabs (Video & Quality, Keybinds & HUD, Folders & FFmpeg)
 * - Full-width rounded setting rows with left pixel icons, right values, and '>' chevrons
 * - Smooth scissor-clipped scrolling so all rows work cleanly on 1366x768 as well as 1080p/4K
 */
public class LiteRecConfigScreen extends Screen {

    private enum RowIcon {
        MONITOR, FPS, LAYERS, CPU, AUDIO, CURSOR, BOLT, PLAY, KEY, HUD, RESET, FOLDER, DOWNLOAD
    }

    private static final class StudioRow {
        private final RowIcon icon;
        private final Supplier<String> label;
        private final Supplier<String> value;
        private final Supplier<Integer> valueColor;
        private final Runnable onClick;

        StudioRow(RowIcon icon, Supplier<String> label, Supplier<String> value,
                  Supplier<Integer> valueColor, Runnable onClick) {
            this.icon = icon;
            this.label = label;
            this.value = value;
            this.valueColor = valueColor;
            this.onClick = onClick;
        }

        RowIcon icon() { return icon; }
        Supplier<String> label() { return label; }
        Supplier<String> value() { return value; }
        Supplier<Integer> valueColor() { return valueColor; }
        Runnable onClick() { return onClick; }
    }

    private static final int C_CARD_BG = 0xFF151519;
    private static final int C_CARD_HOVER = 0xFF1F1F26;
    private static final int C_CARD_BORDER = 0xFF26262F;
    private static final int C_CARD_BORDER_HOVER = 0xFF3E3E4C;
    private static final int C_INFO_BG = 0xFF121216;
    private static final int C_TAB_ACTIVE = 0xFF24242C;
    private static final int C_TAB_INACTIVE = 0xFF141418;
    private static final int C_BTN_BG = 0xFF1C1C22;
    private static final int C_BTN_HOVER = 0xFF26262E;

    private final Screen parent;
    private final LiteRecController controller;
    private final Fabric1201PlatformBridge bridge;
    private final ItemStack grassIcon = new ItemStack(Blocks.GRASS_BLOCK);

    private int activeTab = 0; // 0 = Video, 1 = Binds & HUD, 2 = Folders & FFmpeg
    private int listeningBindIndex = -1;
    private String statusBanner = "";
    private double scrollOffset = 0.0;
    private double targetScroll = 0.0;
    private long lastFrameNs = System.nanoTime();
    private float openProgress = 0.0f;
    private final float[] rowHoverAnim = new float[16];
    private final float[] tabHoverAnim = new float[3];
    private float doneHoverAnim = 0.0f;

    public LiteRecConfigScreen(Screen parent) {
        super(new TranslatableComponent("literec.screen.title"));
        this.parent = parent;
        this.controller = LiteRecEntrypoint.getController();
        this.bridge = LiteRecEntrypoint.getBridge();
    }

    public boolean isListeningForKey() {
        return listeningBindIndex != -1;
    }

    private int panelW() {
        return Math.min(312, Math.max(240, this.width - 16));
    }

    private int panelH() {
        return Math.min(378, Math.max(210, this.height - 14));
    }

    private int panelX() {
        return (this.width - panelW()) / 2;
    }

    private int panelY() {
        return (this.height - panelH()) / 2;
    }

    private List<StudioRow> buildRowsForTab() {
        LiteRecConfig cfg = controller.getConfig();
        List<StudioRow> rows = new ArrayList<>();

        if (activeTab == 0) {
            rows.add(new StudioRow(
                    RowIcon.MONITOR,
                    () -> cleanLabel(new TranslatableComponent("literec.option.resolution", "").getString()),
                    () -> cfg.resolution.label,
                    () -> 0xFFD4D4D8,
                    () -> { cfg.resolution = cfg.resolution.next(); controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.FPS,
                    () -> cleanLabel(new TranslatableComponent("literec.option.fps", "").getString()),
                    () -> cfg.fpsTarget.fps == 0
                            ? new TranslatableComponent("literec.option.fps.auto").getString()
                            : cfg.fpsTarget.label,
                    () -> 0xFFD4D4D8,
                    () -> { cfg.fpsTarget = cfg.fpsTarget.next(); controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.LAYERS,
                    () -> cleanLabel(new TranslatableComponent("literec.option.memory", "").getString()),
                    () -> cfg.bufferMemoryMb + " MB",
                    () -> 0xFFD4D4D8,
                    () -> { cfg.nextMemoryPresetMb(); controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.CPU,
                    () -> cleanLabel(new TranslatableComponent("literec.option.encoder", "").getString()),
                    () -> cfg.encoderType.displayName,
                    () -> 0xFFD4D4D8,
                    () -> { cfg.encoderType = cfg.encoderType.next(); controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.AUDIO,
                    () -> cleanLabel(new TranslatableComponent("literec.option.record_audio", "").getString()),
                    () -> stateText(cfg.recordGameAudio),
                    () -> cfg.recordGameAudio ? 0xFFE4E4E7 : 0xFF71717A,
                    () -> { cfg.recordGameAudio = !cfg.recordGameAudio; controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.CURSOR,
                    () -> cleanLabel(new TranslatableComponent("literec.option.capture_cursor", "").getString()),
                    () -> stateText(cfg.captureCursorInMenus),
                    () -> cfg.captureCursorInMenus ? 0xFFE4E4E7 : 0xFF71717A,
                    () -> { cfg.captureCursorInMenus = !cfg.captureCursorInMenus; controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.BOLT,
                    () -> cleanLabel(new TranslatableComponent("literec.option.lightweight_opt", "").getString()),
                    () -> stateText(cfg.lightweightOptimization),
                    () -> cfg.lightweightOptimization ? 0xFFE4E4E7 : 0xFF71717A,
                    () -> { cfg.lightweightOptimization = !cfg.lightweightOptimization; controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.PLAY,
                    () -> new TranslatableComponent("literec.button.auto_analyze").getString(),
                    () -> "",
                    () -> 0xFFE4E4E7,
                    () -> {
                        HardwareAnalyzer.SystemProfile profile = HardwareAnalyzer.applyAutoSettings(
                                cfg,
                                bridge.getGpuVendor(),
                                bridge.getGpuRenderer(),
                                bridge.getMonitorMaxWidth(),
                                bridge.getMonitorMaxHeight()
                        );
                        controller.saveConfig();
                        statusBanner = new TranslatableComponent("literec.info.auto_applied",
                                profile.recommendedResolution().label,
                                profile.recommendedFps().label,
                                profile.recommendedEncoder().displayName,
                                profile.recommendedBufferMb()).getString();
                    }
            ));
        } else if (activeTab == 1) {
            rows.add(bindRow(0, "key.literec.open_settings", () -> cfg.keyOpenSettings));
            rows.add(bindRow(1, "key.literec.screenshot", () -> cfg.keyScreenshot));
            rows.add(bindRow(2, "key.literec.start_stop", () -> cfg.keyStartStop));
            rows.add(bindRow(3, "key.literec.pause_resume", () -> cfg.keyPauseResume));
            rows.add(new StudioRow(
                    RowIcon.HUD,
                    () -> cleanLabel(new TranslatableComponent("literec.option.show_hud", "").getString()),
                    () -> stateText(cfg.showRecordingHud),
                    () -> cfg.showRecordingHud ? 0xFFE4E4E7 : 0xFF71717A,
                    () -> { cfg.showRecordingHud = !cfg.showRecordingHud; controller.saveConfig(); }
            ));
            rows.add(new StudioRow(
                    RowIcon.RESET,
                    () -> new TranslatableComponent("literec.button.reset_hud").getString(),
                    () -> cfg.hudX + "," + cfg.hudY,
                    () -> 0xFFA1A1AA,
                    () -> { cfg.hudX = 12; cfg.hudY = 12; controller.saveConfig(); }
            ));
        } else {
            rows.add(new StudioRow(
                    RowIcon.FOLDER,
                    () -> new TranslatableComponent("literec.button.open_videos").getString(),
                    () -> "LiteRec/videos",
                    () -> 0xFFA1A1AA,
                    () -> OsFileOpener.openFolderAndSelect(controller.getVideosDir())
            ));
            rows.add(new StudioRow(
                    RowIcon.FOLDER,
                    () -> new TranslatableComponent("literec.button.open_screenshots").getString(),
                    () -> "screenshots/literec",
                    () -> 0xFFA1A1AA,
                    () -> OsFileOpener.openFolderAndSelect(controller.getScreenshotsDir())
            ));
            rows.add(new StudioRow(
                    RowIcon.DOWNLOAD,
                    () -> new TranslatableComponent("literec.button.download_ffmpeg").getString(),
                    () -> ffmpegStatusText(),
                    () -> ffmpegStatusColor(),
                    () -> controller.getFfmpegDownloader().ensureAvailableAsync(cfg.customFfmpegPath, true)
            ));
        }

        return rows;
    }

    private String ffmpegStatusText() {
        FFmpegDownloader dl = controller.getFfmpegDownloader();
        switch (dl.getStatus()) {
            case READY:
                return "OK";
            case DOWNLOADING:
                return dl.getProgressPercent() + "%";
            case FAILED:
                return "ERR";
            default:
                return "...";
        }
    }

    private int ffmpegStatusColor() {
        FFmpegDownloader.Status status = controller.getFfmpegDownloader().getStatus();
        if (status == FFmpegDownloader.Status.READY) return 0xFF4ADE80;
        if (status == FFmpegDownloader.Status.FAILED) return 0xFFF87171;
        return 0xFFD4D4D8;
    }

    private StudioRow bindRow(int index, String keyName, Supplier<Integer> codeSupplier) {
        return new StudioRow(
                RowIcon.KEY,
                () -> new TranslatableComponent(keyName).getString(),
                () -> listeningBindIndex == index
                        ? new TranslatableComponent("literec.button.press_key").getString()
                        : InputConstants.Type.KEYSYM.getOrCreate(codeSupplier.get()).getDisplayName().getString(),
                () -> listeningBindIndex == index ? 0xFFFBBF24 : 0xFFE4E4E7,
                () -> listeningBindIndex = (listeningBindIndex == index ? -1 : index)
        );
    }

    private int totalContentHeight(List<StudioRow> rows) {
        int infoCardH = 34;
        return rows.size() * 25 + 6 + infoCardH;
    }

    private int maxScroll(List<StudioRow> rows, int viewportH) {
        return Math.max(0, totalContentHeight(rows) - viewportH);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (listeningBindIndex != -1) {
            LiteRecConfig cfg = controller.getConfig();
            if (keyCode != GLFW.GLFW_KEY_ESCAPE) {
                IntConsumer setter;
                switch (listeningBindIndex) {
                    case 0:
                        setter = code -> cfg.keyOpenSettings = code;
                        break;
                    case 1:
                        setter = code -> cfg.keyScreenshot = code;
                        break;
                    case 2:
                        setter = code -> cfg.keyStartStop = code;
                        break;
                    case 3:
                        setter = code -> cfg.keyPauseResume = code;
                        break;
                    default:
                        setter = code -> {};
                        break;
                }
                setter.accept(keyCode);
                controller.saveConfig();
                LiteRecEntrypoint.syncMinecraftKeyBindings();
            }
            listeningBindIndex = -1;
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        int px = panelX();
        int py = panelY();
        int pw = panelW();
        int ph = panelH();
        int listTop = py + 82;
        int listBottom = py + ph - 32;
        int viewportH = Math.max(40, listBottom - listTop);

        if (mouseX >= px && mouseX <= px + pw && mouseY >= listTop && mouseY <= listBottom) {
            List<StudioRow> rows = buildRowsForTab();
            int max = maxScroll(rows, viewportH);
            targetScroll = Math.max(0.0, Math.min(max, targetScroll - amount * 22.0));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        int px = panelX();
        int py = panelY();
        int pw = panelW();
        int ph = panelH();

        // Header top-right circular buttons: Gear (switch to binds) & Close
        int closeX = px + pw - 26;
        int gearX = px + pw - 48;
        int btnY = py + 7;
        if (isInside(mouseX, mouseY, closeX, btnY, 18, 18)) {
            onClose();
            return true;
        }
        if (isInside(mouseX, mouseY, gearX, btnY, 18, 18)) {
            activeTab = (activeTab + 1) % 3;
            listeningBindIndex = -1;
            scrollOffset = 0.0;
            targetScroll = 0.0;
            return true;
        }

        // 3 Pill Tabs
        int tabY = py + 56;
        int gap = 4;
        int tabW = (pw - gap * 2) / 3;
        for (int i = 0; i < 3; i++) {
            int tx = px + i * (tabW + gap);
            if (isInside(mouseX, mouseY, tx, tabY, tabW, 20)) {
                activeTab = i;
                listeningBindIndex = -1;
                scrollOffset = 0.0;
                targetScroll = 0.0;
                return true;
            }
        }

        // Done button at bottom
        int doneY = py + ph - 26;
        if (isInside(mouseX, mouseY, px, doneY, pw, 24)) {
            onClose();
            return true;
        }

        // Scrollable setting rows
        int listTop = py + 82;
        int listBottom = py + ph - 32;
        if (mouseX >= px && mouseX <= px + pw && mouseY >= listTop && mouseY <= listBottom) {
            List<StudioRow> rows = buildRowsForTab();
            int viewportH = Math.max(40, listBottom - listTop);
            int maxS = maxScroll(rows, viewportH);
            int scrollInt = (int) Math.round(Math.min(maxS, scrollOffset));

            for (int i = 0; i < rows.size(); i++) {
                int ry = listTop + i * 25 - scrollInt;
                if (isInside(mouseX, mouseY, px, ry, pw, 22)) {
                    rows.get(i).onClick().run();
                    return true;
                }
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(PoseStack poseStack, int mouseX, int mouseY, float delta) {
        GuiGraphics context = new GuiGraphics(this.minecraft, poseStack);
        long nowNs = System.nanoTime();
        float dt = Math.min(0.08f, Math.max(0.001f, (nowNs - lastFrameNs) / 1_000_000_000.0f));
        lastFrameNs = nowNs;
        openProgress = Math.min(1.0f, openProgress + dt * 7.5f);
        float smoothStep = 1.0f - (float) Math.exp(-dt * 18.0f);

        // Deep neutral dark studio background gradient
        context.fillGradient(0, 0, this.width, this.height, 0xEA08080A, 0xF20D0D11);

        int px = panelX();
        int py = panelY() + Math.round((1.0f - openProgress) * 6.0f);
        int pw = panelW();
        int ph = panelH();

        // 1) Header Card
        fillRounded(context, px, py, pw, 50, 6, C_CARD_BG, C_CARD_BORDER);

        // 3D Grass Block emblem scaled cleanly
        context.pose().pushPose();
        context.pose().translate(px + 10.0f, py + 12.0f, 0.0f);
        context.pose().scale(1.6f, 1.6f, 1.0f);
        context.renderItem(grassIcon, 0, 0);
        context.pose().popPose();

        // Title & Subtitle
        context.drawString(this.font, new TextComponent("LiteRec-v1 Studio"), px + 44, py + 12, 0xFFFFFFFF);
        drawScaledText(context, new TranslatableComponent("literec.screen.subtitle").getString(), px + 44, py + 25, 0xFF7D7D8A, 0.82f);

        // Top-right Gear & Close circular pill buttons
        int closeX = px + pw - 26;
        int gearX = px + pw - 48;
        int topBtnY = py + 7;
        boolean hoverGear = isInside(mouseX, mouseY, gearX, topBtnY, 18, 18);
        boolean hoverClose = isInside(mouseX, mouseY, closeX, topBtnY, 18, 18);

        fillRounded(context, gearX, topBtnY, 18, 18, 5, hoverGear ? C_BTN_HOVER : C_BTN_BG, hoverGear ? C_CARD_BORDER_HOVER : C_CARD_BORDER);
        drawPixelGear(context, gearX + 5, topBtnY + 5, 0xFFB4B4BE);

        fillRounded(context, closeX, topBtnY, 18, 18, 5, hoverClose ? 0xFF3A1D22 : C_BTN_BG, hoverClose ? 0xFFEF4444 : C_CARD_BORDER);
        drawPixelClose(context, closeX + 6, topBtnY + 6, 0xFFE4E4E7);

        // Monitor badge pill below gear/close
        int monW = bridge.getMonitorMaxWidth();
        int monH = bridge.getMonitorMaxHeight();
        String monLabel = monW + "x" + monH + " v";
        int badgeW = Math.max(54, Math.round(this.font.width(monLabel) * 0.78f) + 12);
        int badgeX = px + pw - 8 - badgeW;
        int badgeY = py + 29;
        fillRounded(context, badgeX, badgeY, badgeW, 14, 4, 0xFF1D1D23, 0xFF2C2C36);
        drawScaledText(context, monLabel, badgeX + 6, badgeY + 4, 0xFFD4D4D8, 0.78f);

        // 2) 3 Navigation Tab Pills with smooth hover blend
        int tabY = py + 56;
        int gap = 4;
        int tabW = (pw - gap * 2) / 3;
        String[] tabLabels = {
                new TranslatableComponent("literec.tab.video").getString(),
                new TranslatableComponent("literec.tab.binds").getString(),
                new TranslatableComponent("literec.tab.system").getString()
        };

        for (int i = 0; i < 3; i++) {
            int tx = px + i * (tabW + gap);
            boolean active = activeTab == i;
            boolean hovered = isInside(mouseX, mouseY, tx, tabY, tabW, 20);
            tabHoverAnim[i] += ((hovered ? 1.0f : 0.0f) - tabHoverAnim[i]) * smoothStep;
            int bg = active ? C_TAB_ACTIVE : lerpColor(C_TAB_INACTIVE, C_CARD_HOVER, tabHoverAnim[i]);
            int border = active ? 0xFF3F3F4C : lerpColor(C_CARD_BORDER, C_CARD_BORDER_HOVER, tabHoverAnim[i]);
            fillRounded(context, tx, tabY, tabW, 20, 5, bg, border);

            int iconColor = active ? 0xFFF4F4F5 : 0xFF8A8A96;
            int textColor = active ? 0xFFFFFFFF : lerpColor(0xFF9CA3AF, 0xFFE4E4E7, tabHoverAnim[i]);
            drawTabIcon(context, i, tx + 6, tabY + 5, iconColor);
            String label = trimScaled(tabLabels[i], tabW - 22, 0.80f);
            drawScaledText(context, label, tx + 19, tabY + 7, textColor, 0.80f);
        }

        // 3) Smoothly Scrolled Content Area
        int listTop = py + 82;
        int listBottom = py + ph - 32;
        int viewportH = Math.max(40, listBottom - listTop);
        List<StudioRow> rows = buildRowsForTab();
        int maxS = maxScroll(rows, viewportH);
        targetScroll = Math.max(0.0, Math.min(maxS, targetScroll));
        scrollOffset += (targetScroll - scrollOffset) * smoothStep;
        if (Math.abs(targetScroll - scrollOffset) < 0.25) {
            scrollOffset = targetScroll;
        }
        int scrollInt = (int) Math.round(scrollOffset);

        context.enableScissor(px - 1, listTop, px + pw + 1, listBottom);

        for (int i = 0; i < rows.size(); i++) {
            StudioRow row = rows.get(i);
            int ry = listTop + i * 25 - scrollInt;
            if (ry + 22 < listTop || ry > listBottom) continue;

            boolean hovered = mouseY >= listTop && mouseY <= listBottom && isInside(mouseX, mouseY, px, ry, pw, 22);
            if (i < rowHoverAnim.length) {
                rowHoverAnim[i] += ((hovered ? 1.0f : 0.0f) - rowHoverAnim[i]) * smoothStep;
            }
            float hAnim = i < rowHoverAnim.length ? rowHoverAnim[i] : (hovered ? 1.0f : 0.0f);

            int rowBg = lerpColor(C_CARD_BG, C_CARD_HOVER, hAnim);
            int rowBorder = lerpColor(C_CARD_BORDER, C_CARD_BORDER_HOVER, hAnim);
            fillRounded(context, px, ry, pw, 22, 5, rowBg, rowBorder);

            drawRowIcon(context, row.icon(), px + 9, ry + 6, lerpColor(0xFF9CA3AF, 0xFFE4E4E7, hAnim));

            String val = row.value().get();
            int valWidth = val.isEmpty() ? 0 : Math.round(this.font.width(val) * 0.86f);
            int chevronX = px + pw - 13;
            drawChevronRight(context, chevronX, ry + 7, lerpColor(0xFF71717A, 0xFFE4E4E7, hAnim));

            if (!val.isEmpty()) {
                drawScaledText(context, val, chevronX - valWidth - 6, ry + 7, row.valueColor().get(), 0.86f);
            }

            int maxLabelPx = pw - 36 - (valWidth > 0 ? valWidth + 12 : 0);
            String label = trimScaled(row.label().get(), maxLabelPx, 0.88f);
            drawScaledText(context, label, px + 26, ry + 7, lerpColor(0xFFE4E4E7, 0xFFFFFFFF, hAnim), 0.88f);
        }

        // Bottom System / Status Card inside scroll list
        int infoY = listTop + rows.size() * 25 + 4 - scrollInt;
        renderBottomInfoCard(context, px, infoY, pw, monW, monH);

        context.disableScissor();

        // Subtle scrollbar indicator if content overflows
        if (maxS > 0) {
            int trackH = viewportH - 4;
            int thumbH = Math.max(18, (viewportH * trackH) / Math.max(viewportH + 1, totalContentHeight(rows)));
            int thumbY = listTop + 2 + ((trackH - thumbH) * scrollInt) / maxS;
            context.fill(px + pw - 2, thumbY, px + pw, thumbY + thumbH, 0x8871717A);
        }

        // 4) Bottom Pinned "Готово" Button with smooth hover blend
        int doneY = py + ph - 26;
        boolean hoverDone = isInside(mouseX, mouseY, px, doneY, pw, 24);
        doneHoverAnim += ((hoverDone ? 1.0f : 0.0f) - doneHoverAnim) * smoothStep;
        fillRounded(context, px, doneY, pw, 24, 6,
                lerpColor(C_BTN_BG, C_BTN_HOVER, doneHoverAnim),
                lerpColor(C_CARD_BORDER, C_CARD_BORDER_HOVER, doneHoverAnim));
        Component doneText = new TranslatableComponent("literec.button.done");
        int dw = this.font.width(doneText);
        context.drawString(this.font, doneText, px + (pw - dw) / 2, doneY + 8, 0xFFFFFFFF);
    }

    private void renderBottomInfoCard(GuiGraphics context, int px, int y, int pw, int monW, int monH) {
        int h = 34;
        LiteRecConfig cfg = controller.getConfig();
        boolean hasWarning = activeTab == 0 && cfg.resolution.exceedsMonitor(monW, monH);
        int border = hasWarning ? 0xFF78350F : C_CARD_BORDER;
        fillRounded(context, px, y, pw, h, 5, C_INFO_BG, border);
        drawRowIcon(context, activeTab == 2 ? RowIcon.DOWNLOAD : RowIcon.MONITOR, px + 9, y + 11, hasWarning ? 0xFFFBBF24 : 0xFF71717A);

        if (activeTab == 0) {
            if (hasWarning) {
                ResolutionPreset clamped = cfg.resolution.clampToMonitor(monW, monH);
                String l1 = trimScaled(monW + "x" + monH + ": " + cfg.resolution.label + " -> " + clamped.label, pw - 36, 0.80f);
                String l2 = trimScaled("Автосброс под монитор при перезаходе", pw - 36, 0.78f);
                drawScaledText(context, l1, px + 26, y + 7, 0xFFFBBF24, 0.80f);
                drawScaledText(context, l2, px + 26, y + 19, 0xFFD97706, 0.78f);
            } else if (!statusBanner.isEmpty()) {
                drawScaledText(context, trimScaled(statusBanner, pw - 36, 0.78f), px + 26, y + 12, 0xFF4ADE80, 0.78f);
            } else {
                String gpu = bridge.getGpuRenderer().isEmpty() ? "OpenGL GPU" : bridge.getGpuRenderer();
                String l1 = trimScaled("GPU: " + gpu, pw - 36, 0.80f);
                String l2 = trimScaled("MC: " + HardwareAnalyzer.getAllocatedMinecraftRamMb() + " MB • OS: "
                        + HardwareAnalyzer.getSystemPhysicalRamGb() + " GB • " + monW + "x" + monH, pw - 36, 0.78f);
                drawScaledText(context, l1, px + 26, y + 7, 0xFF8A8A96, 0.80f);
                drawScaledText(context, l2, px + 26, y + 19, 0xFF71717A, 0.78f);
            }
        } else if (activeTab == 1) {
            String l1 = trimScaled("Откройте чат (T) и зажмите ЛКМ по виджету REC", pw - 36, 0.78f);
            String l2 = trimScaled("Позиция и конфиг сохраняются автоматически", pw - 36, 0.78f);
            drawScaledText(context, l1, px + 26, y + 7, 0xFF9CA3AF, 0.78f);
            drawScaledText(context, l2, px + 26, y + 19, 0xFF71717A, 0.78f);
        } else {
            FFmpegDownloader dl = controller.getFfmpegDownloader();
            String status;
            switch (dl.getStatus()) {
                case READY:
                    status = new TranslatableComponent("literec.ffmpeg.ready", dl.getResolvedBinary().getFileName().toString()).getString();
                    break;
                case DOWNLOADING:
                    status = new TranslatableComponent("literec.ffmpeg.downloading", dl.getProgressPercent()).getString();
                    break;
                case FAILED:
                    status = new TranslatableComponent("literec.ffmpeg.error", dl.getLastError()).getString();
                    break;
                default:
                    status = new TranslatableComponent("literec.ffmpeg.missing").getString();
                    break;
            }
            int color = dl.getStatus() == FFmpegDownloader.Status.READY ? 0xFF4ADE80
                    : dl.getStatus() == FFmpegDownloader.Status.FAILED ? 0xFFF87171 : 0xFFA1A1AA;
            drawScaledText(context, trimScaled(status, pw - 36, 0.80f), px + 26, y + 7, color, 0.80f);
            if (dl.getStatus() == FFmpegDownloader.Status.DOWNLOADING) {
                int barW = pw - 40;
                context.fill(px + 26, y + 21, px + 26 + barW, y + 25, 0xFF27272A);
                int fillW = Math.max(4, (barW * Math.min(100, Math.max(0, dl.getProgressPercent()))) / 100);
                context.fill(px + 26, y + 21, px + 26 + fillW, y + 25, 0xFF4ADE80);
            } else {
                drawScaledText(context, "config/literec/config.json", px + 26, y + 19, 0xFF71717A, 0.78f);
            }
        }
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    private void drawScaledText(GuiGraphics context, String text, int x, int y, int color, float scale) {
        context.pose().pushPose();
        context.pose().translate(x, y, 0.0f);
        context.pose().scale(scale, scale, 1.0f);
        context.drawString(this.font, new TextComponent(text), 0, 0, color);
        context.pose().popPose();
    }

    private String trimScaled(String text, int maxPx, float scale) {
        int rawMax = Math.max(12, Math.round(maxPx / scale));
        if (this.font.width(text) <= rawMax) {
            return text;
        }
        return this.font.plainSubstrByWidth(text, Math.max(8, rawMax - 7)) + "...";
    }

    private static String stateText(boolean on) {
        return new TranslatableComponent(on ? "literec.state.on" : "literec.state.off").getString();
    }

    private static String cleanLabel(String s) {
        return s.replace(":", "").trim();
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static int lerpColor(int c1, int c2, float t) {
        float clamped = Math.max(0.0f, Math.min(1.0f, t));
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
        int a = Math.round(a1 + (a2 - a1) * clamped);
        int r = Math.round(r1 + (r2 - r1) * clamped);
        int g = Math.round(g1 + (g2 - g1) * clamped);
        int b = Math.round(b1 + (b2 - b1) * clamped);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static void fillRounded(GuiGraphics ctx, int x, int y, int w, int h, int radius, int fillColor, int borderColor) {
        int r = Math.min(radius, Math.min(w / 2, h / 2));
        if (r <= 1) {
            ctx.fill(x, y, x + w, y + h, fillColor);
            ctx.renderOutline(x, y, w, h, borderColor);
            return;
        }
        int aaBorder = (borderColor & 0x00FFFFFF) | (0x55 << 24);
        for (int dy = 0; dy < h; dy++) {
            int inset = 0;
            if (dy < r) {
                double dist = r - dy - 0.5;
                inset = (int) Math.floor(r - Math.sqrt(Math.max(0.0, r * r - dist * dist)));
            } else if (dy >= h - r) {
                double dist = dy - (h - r) + 0.5;
                inset = (int) Math.floor(r - Math.sqrt(Math.max(0.0, r * r - dist * dist)));
            }
            int rx0 = x + inset;
            int rx1 = x + w - inset;
            if (rx1 <= rx0) continue;

            if (inset > 0) {
                ctx.fill(rx0 - 1, y + dy, rx0, y + dy + 1, aaBorder);
                ctx.fill(rx1, y + dy, rx1 + 1, y + dy + 1, aaBorder);
            }

            if (dy == 0 || dy == h - 1) {
                ctx.fill(rx0, y + dy, rx1, y + dy + 1, borderColor);
            } else {
                ctx.fill(rx0, y + dy, rx0 + 1, y + dy + 1, borderColor);
                ctx.fill(rx1 - 1, y + dy, rx1, y + dy + 1, borderColor);
                if (rx1 - rx0 > 2) {
                    ctx.fill(rx0 + 1, y + dy, rx1 - 1, y + dy + 1, fillColor);
                }
            }
        }
    }

    private static void drawChevronRight(GuiGraphics ctx, int x, int y, int color) {
        ctx.fill(x, y, x + 1, y + 2, color);
        ctx.fill(x + 1, y + 1, x + 2, y + 3, color);
        ctx.fill(x + 2, y + 2, x + 3, y + 5, color);
        ctx.fill(x + 1, y + 4, x + 2, y + 6, color);
        ctx.fill(x, y + 5, x + 1, y + 7, color);
    }

    private static void drawPixelGear(GuiGraphics ctx, int x, int y, int color) {
        ctx.fill(x + 3, y, x + 5, y + 8, color);
        ctx.fill(x, y + 3, x + 8, y + 5, color);
        ctx.fill(x + 1, y + 1, x + 7, y + 7, color);
        ctx.fill(x + 3, y + 3, x + 5, y + 5, C_BTN_BG);
    }

    private static void drawPixelClose(GuiGraphics ctx, int x, int y, int color) {
        for (int i = 0; i < 6; i++) {
            ctx.fill(x + i, y + i, x + i + 1, y + i + 1, color);
            ctx.fill(x + 5 - i, y + i, x + 6 - i, y + i + 1, color);
        }
    }

    private static void drawTabIcon(GuiGraphics ctx, int tabIndex, int x, int y, int color) {
        if (tabIndex == 0) {
            // Camera icon
            ctx.fill(x + 2, y + 1, x + 7, y + 2, color);
            ctx.fill(x, y + 2, x + 9, y + 8, color);
            ctx.fill(x + 3, y + 4, x + 6, y + 6, C_TAB_ACTIVE);
        } else if (tabIndex == 1) {
            // Gamepad icon
            ctx.fill(x + 1, y + 2, x + 8, y + 6, color);
            ctx.fill(x, y + 4, x + 2, y + 8, color);
            ctx.fill(x + 7, y + 4, x + 9, y + 8, color);
            ctx.fill(x + 2, y + 3, x + 4, y + 5, C_TAB_ACTIVE);
            ctx.fill(x + 6, y + 3, x + 7, y + 4, C_TAB_ACTIVE);
        } else {
            // Folder icon
            ctx.fill(x, y + 1, x + 4, y + 3, color);
            ctx.fill(x, y + 2, x + 9, y + 8, color);
        }
    }

    private static void drawRowIcon(GuiGraphics ctx, RowIcon icon, int x, int y, int c) {
        switch (icon) {
            case MONITOR: {
                ctx.renderOutline(x, y, 10, 7, c);
                ctx.fill(x + 4, y + 7, x + 6, y + 9, c);
                ctx.fill(x + 2, y + 9, x + 8, y + 10, c);
                break;
            }
            case FPS: {
                ctx.fill(x, y, x + 3, y + 1, c);
                ctx.fill(x, y, x + 1, y + 3, c);
                ctx.fill(x + 7, y, x + 10, y + 1, c);
                ctx.fill(x + 9, y, x + 10, y + 3, c);
                ctx.fill(x, y + 9, x + 3, y + 10, c);
                ctx.fill(x, y + 7, x + 1, y + 10, c);
                ctx.fill(x + 7, y + 9, x + 10, y + 10, c);
                ctx.fill(x + 9, y + 7, x + 10, y + 10, c);
                ctx.fill(x + 3, y + 4, x + 7, y + 6, c);
                break;
            }
            case LAYERS: {
                ctx.fill(x + 1, y + 1, x + 9, y + 3, c);
                ctx.fill(x + 1, y + 4, x + 9, y + 6, c);
                ctx.fill(x + 1, y + 7, x + 9, y + 9, c);
                break;
            }
            case CPU: {
                ctx.renderOutline(x + 2, y + 2, 6, 6, c);
                ctx.fill(x + 4, y + 4, x + 6, y + 6, c);
                ctx.fill(x + 3, y, x + 4, y + 2, c);
                ctx.fill(x + 6, y, x + 7, y + 2, c);
                ctx.fill(x + 3, y + 8, x + 4, y + 10, c);
                ctx.fill(x + 6, y + 8, x + 7, y + 10, c);
                ctx.fill(x, y + 3, x + 2, y + 4, c);
                ctx.fill(x + 8, y + 6, x + 10, y + 7, c);
                break;
            }
            case AUDIO: {
                ctx.renderOutline(x + 1, y + 1, 8, 8, c);
                ctx.fill(x + 4, y + 4, x + 6, y + 6, c);
                break;
            }
            case CURSOR: {
                ctx.fill(x + 3, y, x + 7, y + 6, c);
                ctx.fill(x + 2, y + 5, x + 8, y + 7, c);
                ctx.fill(x + 4, y + 7, x + 6, y + 10, c);
                break;
            }
            case BOLT: {
                ctx.fill(x + 5, y, x + 8, y + 2, c);
                ctx.fill(x + 3, y + 2, x + 6, y + 5, c);
                ctx.fill(x + 2, y + 4, x + 8, y + 6, c);
                ctx.fill(x + 4, y + 6, x + 6, y + 8, c);
                ctx.fill(x + 2, y + 8, x + 5, y + 10, c);
                break;
            }
            case PLAY: {
                ctx.fill(x + 2, y + 1, x + 4, y + 9, c);
                ctx.fill(x + 4, y + 2, x + 6, y + 8, c);
                ctx.fill(x + 6, y + 3, x + 8, y + 7, c);
                ctx.fill(x + 8, y + 4, x + 9, y + 6, c);
                break;
            }
            case KEY: {
                ctx.renderOutline(x, y + 1, 10, 8, c);
                ctx.fill(x + 3, y + 4, x + 7, y + 6, c);
                break;
            }
            case HUD: {
                ctx.renderOutline(x, y + 1, 10, 8, c);
                ctx.fill(x + 2, y + 3, x + 5, y + 6, 0xFFEF4444);
                break;
            }
            case RESET: {
                ctx.renderOutline(x + 1, y + 1, 8, 8, c);
                ctx.fill(x + 4, y + 1, x + 6, y + 3, C_CARD_BG);
                break;
            }
            case FOLDER: {
                ctx.fill(x, y + 1, x + 5, y + 3, c);
                ctx.fill(x, y + 3, x + 10, y + 9, c);
                break;
            }
            case DOWNLOAD: {
                ctx.fill(x + 4, y, x + 6, y + 6, c);
                ctx.fill(x + 2, y + 4, x + 8, y + 6, c);
                ctx.fill(x + 1, y + 8, x + 9, y + 10, c);
                break;
            }
        }
    }
}
