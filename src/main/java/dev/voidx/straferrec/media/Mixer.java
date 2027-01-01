package dev.voidx.straferrec.media;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/** Mixes the sounds that played into one 48 kHz stereo WAV, a small block at a time. */
public final class Mixer {
    private static final int RATE = 48000;
    private static final int BLOCK = 4800;

    private Mixer() {}

    /** Decoded samples of one sound. */
    public interface Pcm extends AutoCloseable {
        int rate();

        int channels();

        /** Fills interleaved samples and returns the number of frames, 0 at the end. */
        int read(short[] target);

        void restart();

        @Override
        void close();
    }

    public static final class Event {
        public double start;                            // seconds on the video; negative = began earlier
        public double end = Double.POSITIVE_INFINITY;
        public float left = 1;
        public float right = 1;
        public float pitch = 1;
        public boolean loop;
        public double fadeIn;                           // seconds
        public double fadeOut;                          // needs a finite end
        public Supplier<Pcm> sound;
    }

    private static final class Voice {
        final Event event;
        final Pcm pcm;
        final short[] buffer;
        final double step;
        int frames;
        int at;
        double part;
        float aLeft, aRight, bLeft, bRight;
        boolean done;

        Voice(Event event, Pcm pcm) {
            this.event = event;
            this.pcm = pcm;
            this.buffer = new short[2048 * pcm.channels()];
            this.step = pcm.rate() * (double) event.pitch / RATE;
            next();
            next();
        }

        void next() {
            aLeft = bLeft;
            aRight = bRight;
            if (at >= frames) {
                frames = pcm.read(buffer);
                if (frames == 0 && event.loop) {
                    pcm.restart();
                    frames = pcm.read(buffer);
                }
                at = 0;
                if (frames == 0) {
                    done = true;
                    bLeft = bRight = 0;
                    return;
                }
            }
            int channels = pcm.channels();
            bLeft = buffer[at * channels];
            bRight = buffer[at * channels + (channels > 1 ? 1 : 0)];
            at++;
        }

        void advance() {
            part += step;
            while (part >= 1 && !done) {
                part -= 1;
                next();
            }
        }
    }

    public static void mix(List<Event> events, double seconds, Path wav) throws IOException {
        List<Event> waiting = new ArrayList<>(events);
        waiting.sort(Comparator.comparingDouble(e -> e.start));
        List<Voice> voices = new ArrayList<>();
        long total = Math.round(seconds * RATE);
        float[] mixed = new float[BLOCK * 2];
        ByteBuffer out = ByteBuffer.allocate(BLOCK * 4).order(ByteOrder.LITTLE_ENDIAN);
        int next = 0;
        try (RandomAccessFile file = new RandomAccessFile(wav.toFile(), "rw")) {
            file.setLength(0);
            file.write(header((int) (total * 4)));
            for (long block = 0; block < total; block += BLOCK) {
                int count = (int) Math.min(BLOCK, total - block);
                while (next < waiting.size() && waiting.get(next).start * RATE < block + count) {
                    Event e = waiting.get(next++);
                    if (e.end * RATE <= block) continue;
                    Pcm pcm = e.sound.get();
                    if (pcm == null) continue;
                    Voice voice = new Voice(e, pcm);
                    // Skip the part that was heard before the recording started.
                    for (long skip = (long) (-e.start * RATE); skip > 0 && !voice.done; skip--) voice.advance();
                    voices.add(voice);
                }
                java.util.Arrays.fill(mixed, 0);
                for (Voice v : voices) {
                    int from = (int) Math.max(0, Math.round(v.event.start * RATE) - block);
                    double stop = v.event.end * RATE - block;
                    for (int i = from; i < count && i < stop && !v.done; i++) {
                        float t = (float) v.part;
                        float gain = 1;
                        if (v.event.fadeIn > 0 || v.event.fadeOut > 0) {
                            double now = (block + i) / (double) RATE;
                            if (v.event.fadeIn > 0) gain *= clampGain((now - v.event.start) / v.event.fadeIn);
                            if (v.event.fadeOut > 0) gain *= clampGain((v.event.end - now) / v.event.fadeOut);
                        }
                        mixed[i * 2] += (v.aLeft + (v.bLeft - v.aLeft) * t) * v.event.left * gain;
                        mixed[i * 2 + 1] += (v.aRight + (v.bRight - v.aRight) * t) * v.event.right * gain;
                        v.advance();
                    }
                }
                for (int i = voices.size() - 1; i >= 0; i--) {
                    Voice v = voices.get(i);
                    if (v.done || v.event.end * RATE <= block + count) {
                        v.pcm.close();
                        voices.remove(i);
                    }
                }
                out.clear();
                for (int i = 0; i < count * 2; i++) {
                    out.putShort((short) Math.max(-32768, Math.min(32767, mixed[i])));
                }
                file.write(out.array(), 0, count * 4);
            }
        } finally {
            for (Voice v : voices) v.pcm.close();
        }
    }

    private static float clampGain(double v) {
        return (float) Math.max(0, Math.min(1, v));
    }

    private static byte[] header(int bytes) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + bytes).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) 2).putInt(RATE).putInt(RATE * 4)
                .putShort((short) 4).putShort((short) 16).put("data".getBytes()).putInt(bytes);
        return b.array();
    }
}
