package com.eterna.literec.mc1214.mixin;

import com.eterna.literec.mc1214.LiteRecEntrypoint;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class KeyboardMixin {

    @Inject(method = "keyPress", at = @At("HEAD"))
    private void literec$onGlobalKey(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        LiteRecEntrypoint.handleGlobalKeyPress(key, action);
    }
}
