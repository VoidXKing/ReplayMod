package dev.voidx.straferrec.mixin;

import dev.voidx.straferrec.StraferRecClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Runs when the finished frame has been copied to the window and is about to be shown. */
@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "runTick", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen()V", shift = At.Shift.AFTER))
    private void straferRec$captureWindow(boolean tick, CallbackInfo info) {
        if (StraferRecClient.recorder != null) StraferRecClient.recorder.shown();
    }
}
