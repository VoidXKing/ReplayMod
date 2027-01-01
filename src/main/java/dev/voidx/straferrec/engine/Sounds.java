package dev.voidx.straferrec.engine;

import dev.voidx.straferrec.media.Mixer;
import dev.voidx.straferrec.media.Project;
import dev.voidx.straferrec.media.Sources;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public final class Sounds {
    private Sounds() {}

    /** An Ogg Vorbis sound held in memory, decoded a little at a time. */
    public static Mixer.Pcm ogg(ByteBuffer data) {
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

    private static Supplier<Mixer.Pcm> file(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".wav")) return () -> Sources.wav(Path.of(path));
        return () -> {
            try {
                byte[] bytes = Files.readAllBytes(Path.of(path));
                return ogg(ByteBuffer.allocateDirect(bytes.length).put(bytes).flip());
            } catch (IOException e) {
                return null;
            }
        };
    }

    /** Writes the whole sound track of an edit. False when it is silent. */
    public static boolean mix(Project p, Path wav) throws IOException {
        List<Mixer.Event> events = new ArrayList<>();
        double total = p.duration();
        double start = 0;
        for (Project.Segment s : p.segments) {
            if (s.volume > 0 && !s.freeze && !s.reverse) {
                Mixer.Event e = new Mixer.Event();
                e.start = start;
                e.end = start + s.length();
                e.left = e.right = s.volume / 100f;
                e.pitch = (float) s.speed;
                if (s.fadeIn) e.fadeIn = Math.min(1, s.length() / 2);
                if (s.fadeOut) e.fadeOut = Math.min(1, s.length() / 2);
                e.sound = () -> Sources.avi(Path.of(s.file), s.in);
                events.add(e);
            }
            start += s.length();
        }
        if (!p.music.isEmpty() && p.musicVolume > 0) {
            Mixer.Event e = new Mixer.Event();
            e.end = total;
            e.loop = true;
            if (p.musicFade) e.fadeIn = e.fadeOut = Math.min(2, total / 3);
            e.left = e.right = p.musicVolume / 100f;
            e.sound = file(p.music);
            events.add(e);
        }
        for (Project.Sound s : p.sounds) {
            Mixer.Event e = new Mixer.Event();
            e.start = s.at;
            e.left = e.right = s.volume / 100f;
            e.sound = file(s.file);
            events.add(e);
        }
        if (events.isEmpty()) return false;
        Mixer.mix(events, total, wav);
        return true;
    }
}
