package com.replaymod.replay;

import com.replaymod.core.ReplayMod;
import de.johni0702.minecraft.gui.utils.EventRegistrations;
import de.johni0702.minecraft.gui.versions.callbacks.PreTickCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;

/** Keeps playback in the recording player's own view instead of a free camera. */
class PlayerViewLock extends EventRegistrations {
    private final ReplayModReplay mod;

    PlayerViewLock(ReplayModReplay mod) {
        this.mod = mod;
    }

    { on(PreTickCallback.EVENT, this::keepPlayerView); }
    private void keepPlayerView() {
        ReplayHandler handler = mod.getReplayHandler();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (handler == null || mc.world == null) return;
        if (!ReplayMod.instance.getSettingsRegistry().get(Setting.LOCK_PLAYER_VIEW)) return;
        Object entity = mc.world.getEntityById(handler.getRecorderId());
        if (entity instanceof PlayerEntity && mc.getCameraEntity() != entity) {
            handler.spectateEntity((PlayerEntity) entity);
        }
    }
}
