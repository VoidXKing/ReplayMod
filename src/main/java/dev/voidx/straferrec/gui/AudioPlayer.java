package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.StraferRecClient;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** Plays 48 kHz stereo samples through the game's sound system. */
final class AudioPlayer {
    private static final int BLOCK = 48000 * 4 / 10;

    private final BlockingQueue<byte[]> blocks = new ArrayBlockingQueue<>(6);
    private final Thread reader;
    private final Process process;
    private int source;
    private float speed = 1;

    AudioPlayer(InputStream pcm, Process process) {
        this.process = process;
        reader = new Thread(() -> {
            try (InputStream in = pcm) {
                while (!Thread.currentThread().isInterrupted()) {
                    byte[] block = in.readNBytes(BLOCK);
                    if (block.length < 4) break;
                    blocks.put(block);
                }
            } catch (IOException | InterruptedException e) {
                // Stopped.
            }
        }, "strafer-rec-sound");
        reader.setDaemon(true);
        reader.start();
    }

    /** Sound of a file from this time on, decoded by FFmpeg. */
    static AudioPlayer ffmpeg(String ffmpeg, String file, double from, double speed) {
        String tempo = speed == 1 ? "anull" : "atempo=" + speed;
        try {
            Process p = new ProcessBuilder(ffmpeg, "-nostdin", "-loglevel", "quiet", "-ss", Double.toString(from),
                    "-i", file, "-vn", "-af", tempo, "-f", "s16le", "-ar", "48000", "-ac", "2", "-")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return new AudioPlayer(p.getInputStream(), p);
        } catch (IOException e) {
            StraferRecClient.LOG.warn("No sound", e);
            return null;
        }
    }

    /** Plays faster with higher pitch; used where FFmpeg is missing. */
    AudioPlayer pitch(double value) {
        speed = (float) value;
        return this;
    }

    /** Call every frame while playing. */
    void update(float volume) {
        if (ALC10.alcGetCurrentContext() == 0) return;
        if (source == 0) {
            source = AL10.alGenSources();
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSourcef(source, AL10.AL_PITCH, speed);
        }
        AL10.alSourcef(source, AL10.AL_GAIN, volume);
        for (int i = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED); i > 0; i--) {
            AL10.alDeleteBuffers(AL10.alSourceUnqueueBuffers(source));
        }
        while (AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED) < 4) {
            byte[] block = blocks.poll();
            if (block == null) break;
            ByteBuffer data = MemoryUtil.memAlloc(block.length & ~3);
            data.put(block, 0, data.capacity()).flip();
            int buffer = AL10.alGenBuffers();
            AL10.alBufferData(buffer, AL10.AL_FORMAT_STEREO16, data, 48000);
            MemoryUtil.memFree(data);
            AL10.alSourceQueueBuffers(source, buffer);
        }
        if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING
                && AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED) > 0) {
            AL10.alSourcePlay(source);
        }
    }

    void close() {
        reader.interrupt();
        if (process != null) process.destroyForcibly();
        if (source != 0 && ALC10.alcGetCurrentContext() != 0) {
            AL10.alSourceStop(source);
            for (int i = AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED); i > 0; i--) {
                AL10.alDeleteBuffers(AL10.alSourceUnqueueBuffers(source));
            }
            AL10.alDeleteSources(source);
        }
        source = 0;
    }
}
