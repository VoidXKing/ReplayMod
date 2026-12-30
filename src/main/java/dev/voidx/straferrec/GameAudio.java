package dev.voidx.straferrec;

import dev.voidx.straferrec.media.Mixer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Remembers which game sounds play, where and how loud, and rebuilds the sound track from the
 * game's own sound files. This records game sound only, not the microphone or other programs.
 */
public final class GameAudio implements SoundEventListener {
    private static final class Heard {
        SoundInstance instance;
        Identifier file;
        float left;
        float right;
        float pitch;
        boolean loop;
        long at;
        int ticks;
        Mixer.Event event; // set while recording
    }

    private final List<Heard> playing = new ArrayList<>();
    private List<Mixer.Event> events;
    private final Map<Mixer.Event, Identifier> finished = new HashMap<>();

    @Override
    public void onPlaySound(SoundInstance sound, WeighedSoundEvents set, float range) {
        Minecraft mc = Minecraft.getInstance();
        if (sound.getSound() == null) return;
        Heard h = new Heard();
        h.instance = sound;
        h.file = sound.getSound().getPath();
        h.pitch = Math.max(0.5f, Math.min(2f, sound.getPitch()));
        h.loop = sound.isLooping();
        h.at = System.nanoTime();
        float gain = Math.max(0, Math.min(1, sound.getVolume()))
                * mc.options.getSoundSourceVolume(sound.getSource());
        if (sound.getSource() != SoundSource.MASTER) gain *= mc.options.getSoundSourceVolume(SoundSource.MASTER);
        float pan = 0;
        if (!sound.isRelative() && sound.getAttenuation() == SoundInstance.Attenuation.LINEAR && mc.player != null) {
            double dx = sound.getX() - mc.player.getX();
            double dy = sound.getY() - mc.player.getEyeY();
            double dz = sound.getZ() - mc.player.getZ();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double reach = Math.max(sound.getVolume(), 1) * sound.getSound().getAttenuationDistance();
            gain *= (float) Math.max(0, 1 - distance / reach);
            if (distance > 0.5) {
                double yaw = Math.toRadians(mc.player.getYRot());
                pan = (float) ((-dx * Math.cos(yaw) - dz * Math.sin(yaw)) / distance);
            }
        }
        if (gain <= 0.001f) return;
        h.left = gain * (1 - Math.max(0, pan) * 0.6f);
        h.right = gain * (1 + Math.min(0, pan) * 0.6f);
        playing.add(h);
        if (events != null) add(h);
    }

    private void add(Heard h) {
        Recorder r = StraferRecClient.recorder;
        if (r.isPaused()) return;
        Mixer.Event e = new Mixer.Event();
        e.start = r.seconds() - (System.nanoTime() - h.at) / 1e9;
        e.left = h.left;
        e.right = h.right;
        e.pitch = h.pitch;
        e.loop = h.loop;
        h.event = e;
        events.add(e);
    }

    void begin() {
        events = new ArrayList<>();
        for (Heard h : playing) add(h); // music and rain that were already playing
    }

    /** Notices sounds that stopped. */
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        for (int i = playing.size() - 1; i >= 0; i--) {
            Heard h = playing.get(i);
            if (++h.ticks < 3 || mc.getSoundManager().isActive(h.instance)) continue;
            if (h.event != null) {
                h.event.end = StraferRecClient.recorder.seconds();
                finished.put(h.event, h.file);
            }
            playing.remove(i);
        }
    }

    /** Ends collecting and prepares the sound files for mixing on another thread. */
    List<Mixer.Event> end() {
        List<Mixer.Event> result = events;
        events = null;
        if (result == null) return List.of();
        Map<Identifier, ByteBuffer> files = new HashMap<>();
        Map<Mixer.Event, Identifier> source = new HashMap<>();
        for (Heard h : playing) {
            if (h.event != null) source.put(h.event, h.file);
            h.event = null;
        }
        source.putAll(finished);
        finished.clear();
        Minecraft mc = Minecraft.getInstance();
        for (Mixer.Event e : result) {
            Identifier id = source.get(e);
            if (id == null) continue;
            ByteBuffer data = files.computeIfAbsent(id, key -> {
                try (InputStream in = mc.getResourceManager().open(key)) {
                    byte[] bytes = in.readAllBytes();
                    return ByteBuffer.allocateDirect(bytes.length).put(bytes).flip();
                } catch (IOException ex) {
                    return null;
                }
            });
            if (data != null) e.sound = () -> open(data);
        }
        result.removeIf(e -> e.sound == null);
        return result;
    }

    private static Mixer.Pcm open(ByteBuffer data) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer error = stack.mallocInt(1);
            long handle = STBVorbis.stb_vorbis_open_memory(data, error, null);
            if (handle == 0) return null;
            STBVorbisInfo info = STBVorbis.stb_vorbis_get_info(handle, STBVorbisInfo.malloc(stack));
            int channels = info.channels();
            int rate = info.sample_rate();
            ShortBuffer buffer = MemoryUtil.memAllocShort(2048 * channels);
            return new Mixer.Pcm() {
                @Override
                public int rate() {
                    return rate;
                }

                @Override
                public int channels() {
                    return channels;
                }

                @Override
                public int read(short[] target) {
                    buffer.clear();
                    int frames = STBVorbis.stb_vorbis_get_samples_short_interleaved(handle, channels, buffer);
                    buffer.get(0, target, 0, frames * channels);
                    return frames;
                }

                @Override
                public void restart() {
                    STBVorbis.stb_vorbis_seek_start(handle);
                }

                @Override
                public void close() {
                    STBVorbis.stb_vorbis_close(handle);
                    MemoryUtil.memFree(buffer);
                }
            };
        }
    }
}
