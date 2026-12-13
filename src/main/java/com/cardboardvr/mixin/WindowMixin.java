package com.cardboardvr.mixin;

import com.cardboardvr.CardboardRenderer;
import com.cardboardvr.CardboardVRClient;
import net.minecraft.client.util.Window;
import net.minecraft.client.util.tracy.TracyFrameCapturer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public abstract class WindowMixin {
    @Shadow
    public abstract int getFramebufferWidth();

    @Shadow
    public abstract int getFramebufferHeight();

    @Inject(method = "swapBuffers", at = @At("HEAD"))
    private void cardboardvr$onSwapBuffers(@Nullable TracyFrameCapturer capturer, CallbackInfo ci) {
        if (CardboardVRClient.enabled) {
            CardboardRenderer.apply(this.getFramebufferWidth(), this.getFramebufferHeight());
        }
    }
}
