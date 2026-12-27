package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.mc12111.Fabric1201PlatformBridge;
import com.eterna.literec.mc12111.LiteRecEntrypoint;
import com.mojang.blaze3d.audio.SoundBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.util.OptionalInt;

/**
 * Captures compact native-rate PCM samples before SoundBuffer uploads/clears them.
 * Skips entirely in zero-idle eco mode while not recording.
 */
@Mixin(SoundBuffer.class)
public class StaticSoundMixin {
    @Shadow private ByteBuffer data;
    @Shadow @Final private AudioFormat format;

    @Inject(method = "getAlBuffer", at = @At("HEAD"))
    private void literec$cachePcmBeforeUpload(CallbackInfoReturnable<OptionalInt> cir) {
        if (this.data == null) return;
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (bridge == null || bridge.getAudioCapturer().shouldSkipCaching()) return;
        bridge.getAudioCapturer().cacheSoundBuffer((SoundBuffer) (Object) this, this.data, this.format);
    }
}
