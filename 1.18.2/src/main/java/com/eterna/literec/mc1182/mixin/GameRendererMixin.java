package com.eterna.literec.mc1182.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc1182.Fabric1201PlatformBridge;
import com.eterna.literec.mc1182.LiteRecEntrypoint;
import com.eterna.literec.mc1182.gui.GuiGraphics;
import com.eterna.literec.mc1182.gui.RecordingHudOverlay;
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
 * 1.18.2 GameRenderer.render(float, long, boolean) ends right after the screen /
 * overlay GUI pass with the GUI ortho projection and model-view still active.
 * Hooking at RETURN runs after all vanilla GUI layers were drawn:
 * 1) Draws optional software cursor into the frame before capture
 * 2) Captures the clean framebuffer via async PBOs
 * 3) Renders the floating REC HUD widget & toasts AFTER capture
 * Also feeds the frame counter used for the measured client FPS (Minecraft has no getFps() in 1.17/1.18).
 */
@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow @Final private Minecraft minecraft;

    @Inject(method = "render", at = @At("RETURN"))
    private void literec$onAfterGuiDraw(float partialTicks, long nanoTime, boolean renderWorldIn, CallbackInfo ci) {
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (bridge != null) bridge.onFrameRendered();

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
