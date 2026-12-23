package com.eterna.literec.mc1215.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc1215.LiteRecEntrypoint;
import com.eterna.literec.mc1215.gui.RecordingHudOverlay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderBuffers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks right after GameRenderer.render flushes its GuiGraphics (while GUI ortho
 * projection is still active):
 * 1) Draws optional software cursor into the frame before capture
 * 2) Captures the clean framebuffer via async PBOs
 * 3) Renders the floating REC HUD widget & toasts AFTER capture
 */
@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private RenderBuffers renderBuffers;

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;flush()V",
                    shift = At.Shift.AFTER,
                    ordinal = 1
            )
    )
    private void literec$onAfterGuiDraw(DeltaTracker deltaTracker, boolean renderWorldIn, CallbackInfo ci) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null) return;

        if (RecordingHudOverlay.needsPreRender()) {
            GuiGraphics preContext = new GuiGraphics(minecraft, renderBuffers.bufferSource());
            RecordingHudOverlay.renderBeforeCapture(preContext);
            preContext.flush();
        }

        controller.onFrameEnd();

        if (RecordingHudOverlay.needsPostRender()) {
            GuiGraphics postContext = new GuiGraphics(minecraft, renderBuffers.bufferSource());
            RecordingHudOverlay.renderOverlayAfterCapture(postContext);
            postContext.flush();
        }
    }
}
