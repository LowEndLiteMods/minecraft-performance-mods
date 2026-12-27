package com.eterna.literec.mc1194.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Minimal 1.19.x stand-in for 1.20+'s net.minecraft.client.gui.GuiGraphics.
 * Wraps a PoseStack and forwards to the 1.19.4 GuiComponent / Font / ItemRenderer APIs
 * so the Studio GUI and REC HUD overlay code compiles unchanged.
 */
public class GuiGraphics {

    private static final class GradientAccess extends GuiComponent {
        static void gradient(PoseStack pose, int x1, int y1, int x2, int y2, int colorFrom, int colorTo) {
            fillGradient(pose, x1, y1, x2, y2, colorFrom, colorTo);
        }
    }

    private final Minecraft minecraft;
    private final PoseStack pose;

    public GuiGraphics(Minecraft minecraft, PoseStack pose) {
        this.minecraft = minecraft;
        this.pose = pose != null ? pose : new PoseStack();
    }

    public PoseStack pose() {
        return this.pose;
    }

    public void drawManaged(Runnable runnable) {
        runnable.run();
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        GuiComponent.fill(this.pose, x1, y1, x2, y2, color);
    }

    public void fillGradient(int x1, int y1, int x2, int y2, int colorFrom, int colorTo) {
        GradientAccess.gradient(this.pose, x1, y1, x2, y2, colorFrom, colorTo);
    }

    public void renderOutline(int x, int y, int width, int height, int color) {
        GuiComponent.renderOutline(this.pose, x, y, width, height, color);
    }

    public void enableScissor(int x1, int y1, int x2, int y2) {
        GuiComponent.enableScissor(x1, y1, x2, y2);
    }

    public void disableScissor() {
        GuiComponent.disableScissor();
    }

    public void drawString(Font font, Component text, int x, int y, int color) {
        font.drawShadow(this.pose, text, (float) x, (float) y, color);
    }

    public void drawString(Font font, String text, int x, int y, int color) {
        font.drawShadow(this.pose, text, (float) x, (float) y, color);
    }

    public void renderItem(ItemStack stack, int x, int y) {
        this.minecraft.getItemRenderer().renderGuiItem(this.pose, stack, x, y);
    }
}
