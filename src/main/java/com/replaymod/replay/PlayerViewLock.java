package com.replaymod.replay;

import com.replaymod.core.ReplayMod;
import com.replaymod.replaystudio.replay.ReplayFile;
import de.johni0702.minecraft.gui.utils.EventRegistrations;
import de.johni0702.minecraft.gui.versions.callbacks.PreTickCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.player.PlayerEntity;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** Keeps playback in the recording player's own view, including their F5 switches. */
class PlayerViewLock extends EventRegistrations {
    private final ReplayModReplay mod;
    private final TreeMap<Integer, Integer> views = new TreeMap<>();
    private ReplayHandler loaded;
    private Perspective before;
    private int applied = -1;

    PlayerViewLock(ReplayModReplay mod) {
        this.mod = mod;
    }

    { on(PreTickCallback.EVENT, this::keepPlayerView); }
    private void keepPlayerView() {
        ReplayHandler handler = mod.getReplayHandler();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (handler == null) {
            if (before != null) mc.options.setPerspective(before);
            before = null;
            loaded = null;
            return;
        }
        if (mc.world == null) return;
        if (!ReplayMod.instance.getSettingsRegistry().get(Setting.LOCK_PLAYER_VIEW)) return;
        if (handler != loaded) load(handler);
        Object entity = mc.world.getEntityById(handler.getRecorderId());
        if (!(entity instanceof PlayerEntity)) return;
        if (mc.getCameraEntity() != entity) handler.spectateEntity((PlayerEntity) entity);
        Map.Entry<Integer, Integer> view = views.floorEntry(handler.getReplaySender().currentTimeStamp());
        Perspective[] all = Perspective.values();
        if (view != null && view.getValue() != applied && view.getValue() >= 0 && view.getValue() < all.length) {
            applied = view.getValue();
            mc.options.setPerspective(all[applied]);
        }
    }

    private void load(ReplayHandler handler) {
        loaded = handler;
        applied = -1;
        views.clear();
        if (before == null) before = MinecraftClient.getInstance().options.getPerspective();
        ReplayFile file = handler.getReplayFile();
        try {
            synchronized (file) {
                com.google.common.base.Optional<InputStream> in = file.get("strafer_views.txt");
                if (!in.isPresent()) return;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(in.get(), StandardCharsets.UTF_8))) {
                    for (String line; (line = reader.readLine()) != null; ) {
                        String[] parts = line.split(" ");
                        if (parts.length == 2) views.put(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
                    }
                }
            }
        } catch (Exception e) {
            ReplayModReplay.LOGGER.warn("Could not read recorded camera views", e);
        }
    }
}
