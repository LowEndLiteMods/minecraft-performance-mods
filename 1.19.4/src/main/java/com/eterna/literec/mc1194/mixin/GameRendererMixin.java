package com.eterna.literec.mc1194.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc1194.LiteRecEntrypoint;
import com.eterna.literec.mc1194.gui.GuiGraphics;
import com.eterna.literec.mc1194.gui.RecordingHudOverlay;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks right after GameRenderer.render has drawn all GUI layers (screen + toasts)
 * while the GUI ortho projection is still active (before modelview stack pop):
 * 1) Draws optional software cursor into the frame before capture
 * 2) Captures the clean framebuffer via async PBOs
 * 3) Renders the floating REC HUD widget & toasts AFTER capture
 */
@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow @Final private Minecraft minecraft;

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/ToastComponent;render(Lcom/mojang/blaze3d/vertex/PoseStack;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void literec$onAfterGuiDraw(float partialTicks, long nanoTime, boolean renderWorldIn, CallbackInfo ci) {
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null) return;

        if (RecordingHudOverlay.needsPreRender()) {
            GuiGraphics preContext = new GuiGraphics(minecraft, new PoseStack());
            RecordingHudOverlay.renderBeforeCapture(preContext);
        }

        controller.onFrameEnd();

        if (RecordingHudOverlay.needsPostRender()) {
            GuiGraphics postContext = new GuiGraphics(minecraft, new PoseStack());
            RecordingHudOverlay.renderOverlayAfterCapture(postContext);
        }
    }
}
