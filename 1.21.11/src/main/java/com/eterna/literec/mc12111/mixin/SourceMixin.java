package com.eterna.literec.mc12111.mixin;

import com.eterna.literec.core.capture.LiteRecController;
import com.eterna.literec.mc12111.Fabric1201PlatformBridge;
import com.eterna.literec.mc12111.LiteRecEntrypoint;
import com.eterna.literec.mc12111.capture.OpenAlAudioCapturer;
import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.minecraft.client.sounds.AudioStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors Minecraft sound effect playback into OpenAlAudioCapturer's fixed-point software mixer.
 */
@Mixin(Channel.class)
public class SourceMixin {
    @Unique
    private OpenAlAudioCapturer.PcmClip literec$clip;
    @Unique
    private float literec$volume = 1.0f;
    @Unique
    private float literec$pitch = 1.0f;

    @Inject(method = "attachStaticBuffer", at = @At("HEAD"))
    private void literec$onSetBuffer(SoundBuffer sound, CallbackInfo ci) {
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        this.literec$clip = bridge != null ? bridge.getAudioCapturer().getClip(sound) : null;
    }

    @Inject(method = "attachBufferStream", at = @At("HEAD"))
    private void literec$onSetStream(AudioStream stream, CallbackInfo ci) {
        this.literec$clip = null;
    }

    @Inject(method = "setVolume", at = @At("HEAD"))
    private void literec$onSetVolume(float volume, CallbackInfo ci) {
        this.literec$volume = volume;
    }

    @Inject(method = "setPitch", at = @At("HEAD"))
    private void literec$onSetPitch(float pitch, CallbackInfo ci) {
        this.literec$pitch = pitch;
    }

    @Inject(method = "play", at = @At("HEAD"))
    private void literec$onPlay(CallbackInfo ci) {
        if (this.literec$clip == null || this.literec$volume <= 0.005f) return;
        LiteRecController controller = LiteRecEntrypoint.getController();
        if (controller == null
                || !controller.getConfig().recordGameAudio
                || controller.getState() != LiteRecController.RecordingState.RECORDING) {
            return;
        }
        Fabric1201PlatformBridge bridge = LiteRecEntrypoint.getBridge();
        if (bridge != null) {
            bridge.getAudioCapturer().playClip(this.literec$clip, this.literec$volume, this.literec$pitch);
        }
    }
}
