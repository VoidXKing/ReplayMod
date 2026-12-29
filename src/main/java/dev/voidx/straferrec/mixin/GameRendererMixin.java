package dev.voidx.straferrec.mixin;

import dev.voidx.straferrec.StraferRecClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Runs after the whole screen (world, HUD and menus) has been drawn. */
@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void straferRec$captureScreen(DeltaTracker delta, boolean renderLevel, CallbackInfo info) {
        if (StraferRecClient.recorder != null) StraferRecClient.recorder.frame();
    }
}
