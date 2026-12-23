package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.LiteRecEntrypoint;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class KeyboardMixin {

    @Inject(method = "keyPress", at = @At("HEAD"))
    private void literec$onGlobalKey(long window, int action, KeyEvent event, CallbackInfo ci) {
        LiteRecEntrypoint.handleGlobalKeyPress(event.key(), action);
    }
}
