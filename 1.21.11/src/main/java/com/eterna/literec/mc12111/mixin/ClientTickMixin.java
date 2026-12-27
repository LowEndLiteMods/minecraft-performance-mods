package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.LiteRecEntrypoint;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces Fabric API ClientTickEvents.END_CLIENT_TICK without depending on Fabric API. */
@Mixin(Minecraft.class)
public class ClientTickMixin {

    @Inject(method = "tick", at = @At("TAIL"))
    private void literec$onClientTick(CallbackInfo ci) {
        LiteRecEntrypoint.onClientTick((Minecraft) (Object) this);
    }
}
