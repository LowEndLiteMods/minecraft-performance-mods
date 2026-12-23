package com.eterna.literec.mc2612.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc2612.LiteRecEntrypoint;
import com.eterna.literec.mc2612.gui.RecordingHudOverlay;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.1+ GUI extraction pipeline (split GameRenderer.extract/render):
 * <p>
 * GUI is extracted into {@code gameRenderState.guiRenderState} via {@code GuiGraphicsExtractor}
 * and drawn by {@code guiRenderer.render(GpuBufferSlice)} in {@code GameRenderer.render}
 * (followed by {@code guiRenderer.endFrame()}). {@code GuiRenderer.render} resets the render state
 * at the end.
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
    @Shadow @Final private GameRenderState gameRenderState;
    @Shadow @Final private FogRenderer fogRenderer;

    private GuiGraphicsExtractor literec$newGuiGraphics() {
        Window window = minecraft.getWindow();
        int mouseX = window != null ? (int) minecraft.mouseHandler.getScaledXPos(window) : 0;
        int mouseY = window != null ? (int) minecraft.mouseHandler.getScaledYPos(window) : 0;
        GuiRenderState guiRenderState = gameRenderState.guiRenderState;
        return new GuiGraphicsExtractor(minecraft, guiRenderState, mouseX, mouseY);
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
            GuiGraphicsExtractor preContext = literec$newGuiGraphics();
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
            GuiGraphicsExtractor postContext = literec$newGuiGraphics();
            RecordingHudOverlay.renderOverlayAfterCapture(postContext);
            guiRenderer.render(fogRenderer.getBuffer(FogRenderer.FogMode.NONE));
        }
    }
}
