package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.LiteRecEntrypoint;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces Fabric API ClientLifecycleEvents.CLIENT_STOPPING without depending on Fabric API. */
@Mixin(Minecraft.class)
public class ClientStopMixin {

    @Inject(method = "close", at = @At("HEAD"))
    private void literec$onClientStop(CallbackInfo ci) {
        LiteRecEntrypoint.onClientStopping();
    }
}
