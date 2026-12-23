package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc12111.LiteRecEntrypoint;
import com.eterna.literec.mc12111.gui.RecordingHudOverlay;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.21.6+ deferred GUI rendering (GuiRenderState + GuiRenderer), 1.21.11 variant:
 * the GuiGraphics constructor additionally takes the scaled mouse position
 * (GuiGraphics(Minecraft, GuiRenderState, int mouseX, int mouseY)).
 * <p>
 * Hook 1 (before GuiRenderer.render): appends the optional software cursor to the render state,
 * so it is drawn on top of the vanilla GUI and ends up inside the captured frame.
 * Hook 2 (after GuiRenderer.render): the main framebuffer now holds the complete frame
 * (world + GUI + cursor), so we capture it via async PBOs / screenshots. Afterwards we draw the
 * floating REC HUD widget & toasts into the (freshly reset) render state and flush it with a
 * second GuiRenderer.render pass - those pixels are visible on screen but never captured.
 */
@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private GuiRenderer guiRenderer;
    @Shadow @Final private GuiRenderState guiRenderState;
    @Shadow @Final private FogRenderer fogRenderer;

    private GuiGraphics literec$newGuiGraphics() {
        Window window = minecraft.getWindow();
        int mouseX = window != null ? (int) minecraft.mouseHandler.getScaledXPos(window) : 0;
        int mouseY = window != null ? (int) minecraft.mouseHandler.getScaledYPos(window) : 0;
        return new GuiGraphics(minecraft, guiRenderState, mouseX, mouseY);
    }

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
                    shift = At.Shift.BEFORE
            )
    )
    private void literec$beforeGuiRender(DeltaTracker deltaTracker, boolean renderWorldIn, CallbackInfo ci) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null) return;

        if (RecordingHudOverlay.needsPreRender()) {
            GuiGraphics preContext = literec$newGuiGraphics();
            RecordingHudOverlay.renderBeforeCapture(preContext);
        }
    }

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void literec$afterGuiRender(DeltaTracker deltaTracker, boolean renderWorldIn, CallbackInfo ci) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null) return;

        controller.onFrameEnd();

        if (RecordingHudOverlay.needsPostRender()) {
            // GuiRenderer.render() resets guiRenderState at the end, so it is empty here.
            // Drawing into it and rendering again draws ONLY the HUD overlay on top (not captured).
            GuiGraphics postContext = literec$newGuiGraphics();
            RecordingHudOverlay.renderOverlayAfterCapture(postContext);
            guiRenderer.render(fogRenderer.getBuffer(FogRenderer.FogMode.NONE));
        }
    }
}
