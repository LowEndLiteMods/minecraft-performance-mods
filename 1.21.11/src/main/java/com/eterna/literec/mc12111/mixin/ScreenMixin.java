package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.Fabric1201PlatformBridge;
import com.eterna.literec.mc12111.LiteRecEntrypoint;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.21.11: chat click handling moved from Screen#handleComponentClicked(Style) to
 * ChatScreen#handleComponentClicked(Style, boolean). Intercepts [Open] and [Open Folder]
 * chat clicks locally on the client so they always work reliably in singleplayer and multiplayer.
 */
@Mixin(ChatScreen.class)
public class ScreenMixin {

    @Inject(method = "handleComponentClicked", at = @At("HEAD"), cancellable = true)
    private void literec$handleTextClick(Style style, boolean insertionMode, CallbackInfoReturnable<Boolean> cir) {
        if (insertionMode || style == null) return;
        ClickEvent event = style.getClickEvent();
        if (!(event instanceof ClickEvent.RunCommand)) {
            return;
        }
        String command = ((ClickEvent.RunCommand) event).command();
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (bridge != null && bridge.handleClientClickCommand(command)) {
            cir.setReturnValue(true);
        }
    }
}
