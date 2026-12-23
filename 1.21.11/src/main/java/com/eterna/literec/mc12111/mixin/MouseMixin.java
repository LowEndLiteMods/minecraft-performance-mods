package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.gui.RecordingHudOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public class MouseMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow private double xpos;
    @Shadow private double ypos;

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void literec$onMouseButton(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        if (minecraft.getWindow() == null) return;
        int button = buttonInfo.button();
        double scale = minecraft.getWindow().getGuiScale();
        double scaledX = scale > 0 ? xpos / scale : xpos;
        double scaledY = scale > 0 ? ypos / scale : ypos;

        if (action == GLFW.GLFW_PRESS) {
            if (RecordingHudOverlay.handleMouseDown(scaledX, scaledY, button)) {
                ci.cancel();
            }
        } else if (action == GLFW.GLFW_RELEASE) {
            if (RecordingHudOverlay.handleMouseUp(button)) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "onMove", at = @At("HEAD"))
    private void literec$onCursorPos(long window, double xpos, double ypos, CallbackInfo ci) {
        if (minecraft.getWindow() == null) return;
        double scale = minecraft.getWindow().getGuiScale();
        double scaledX = scale > 0 ? xpos / scale : xpos;
        double scaledY = scale > 0 ? ypos / scale : ypos;
        RecordingHudOverlay.handleMouseMove(scaledX, scaledY);
    }
}
