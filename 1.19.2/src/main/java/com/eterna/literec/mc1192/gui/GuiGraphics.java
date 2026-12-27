package com.eterna.literec.mc1192.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Minimal 1.19.x stand-in for 1.20+'s net.minecraft.client.gui.GuiGraphics (1.19.2 flavour).
 * 1.19.2 notes:
 *  - GuiComponent.fillGradient(PoseStack, x1, y1, x2, y2, from, to) is an INSTANCE protected method
 *  - GuiComponent.renderOutline does not exist -> drawn here with fill strips
 *  - ItemRenderer.renderGuiItem(ItemStack, int, int) takes no PoseStack and uses the RenderSystem
 *    model-view stack, so the wrapper pose is applied to that stack around the call.
 */
public class GuiGraphics {

    private static final class GradientAccess extends GuiComponent {
        void gradient(PoseStack pose, int x1, int y1, int x2, int y2, int colorFrom, int colorTo) {
            this.fillGradient(pose, x1, y1, x2, y2, colorFrom, colorTo);
        }
    }

    private static final GradientAccess GRADIENT = new GradientAccess();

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
        GRADIENT.gradient(this.pose, x1, y1, x2, y2, colorFrom, colorTo);
    }

    public void renderOutline(int x, int y, int width, int height, int color) {
        fill(x, y, x + width, y + 1, color);
        fill(x, y + height - 1, x + width, y + height, color);
        fill(x, y + 1, x + 1, y + height - 1, color);
        fill(x + width - 1, y + 1, x + width, y + height - 1, color);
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
        PoseStack mv = RenderSystem.getModelViewStack();
        mv.pushPose();
        mv.mulPoseMatrix(this.pose.last().pose());
        RenderSystem.applyModelViewMatrix();
        try {
            this.minecraft.getItemRenderer().renderGuiItem(stack, x, y);
        } finally {
            mv.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }
}
