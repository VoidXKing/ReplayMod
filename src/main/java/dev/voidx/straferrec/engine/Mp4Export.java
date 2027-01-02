package dev.voidx.straferrec.engine;

import dev.voidx.straferrec.media.Avi;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Turns one of our AVI videos into an MP4 (H.264 and AAC) that phone galleries play. The video
 * is cut into pieces of about two seconds which are encoded on several cores at once.
 */
public final class Mp4Export {
    /** Turns a JPEG picture into 0xAABBGGRR values. */
    public interface Decoder extends AutoCloseable {
        int[] decode(byte[] jpeg) throws IOException;

        @Override
        default void close() {}
    }

    /** A picture of the source and the time it stays on screen. */
    private record Shot(int picture, long duration) {}

    private static final class Tools {
        Avi.Reader reader;
        Decoder decoder;
        H264 video;
    }

    private Mp4Export() {}

    /**
     * maxFps 0 keeps every picture. quality is 0 (small file), 1 or 2 (best). percent gets 0..100.
     */
    public static void run(Path source, Path target, int maxFps, int quality, int threads,
                           Supplier<Decoder> decoders, IntConsumer percent) throws IOException, InterruptedException {
        int qp = quality <= 0 ? 30 : quality == 1 ? 25 : 21;
        int width;
        int height;
        double fps;
        List<Shot> shots;
        try (Avi.Reader reader = new Avi.Reader(source)) {
            // MP4 sizes must be even.
            width = reader.width & ~1;
            height = reader.height & ~1;
            fps = reader.fps;
            shots = plan(reader, maxFps);
        }
        double shown = maxFps > 0 ? Math.min(fps, maxFps) : fps;
        int group = (int) Math.max(15, Math.min(120, Math.round(shown * 2)));
        List<Tools> open = new ArrayList<>();
        ThreadLocal<Tools> tools = new ThreadLocal<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads), task -> {
            Thread thread = new Thread(task, "strafer-rec-mp4");
            thread.setPriority(Thread.NORM_PRIORITY - 2);
            thread.setDaemon(true);
            return thread;
        });
        AtomicInteger finished = new AtomicInteger();
        H264 headers = new H264(width, height, (int) Math.ceil(shown), qp);
        boolean complete = false;
        try (Mp4 mp4 = new Mp4(target, width, height, headers.sps(), headers.pps());
             Avi.Reader sound = new Avi.Reader(source);
             InputStream pcm = sound.hasAudio() ? sound.audio(0) : null) {
            ArrayDeque<Future<List<byte[]>>> waiting = new ArrayDeque<>();
            ArrayDeque<List<Shot>> parts = new ArrayDeque<>();
            Aac aac = new Aac();
            byte[] block = new byte[Aac.FRAME * 4];
            short[] samples = new short[Aac.FRAME * 2];
            long videoTime = 0;
            long audioTime = 0;
            boolean soundLeft = pcm != null;
            int next = 0;
            while (next < shots.size() || !waiting.isEmpty()) {
                if (Thread.interrupted()) throw new InterruptedException();
                while (next < shots.size() && waiting.size() <= threads) {
                    List<Shot> part = shots.subList(next, Math.min(shots.size(), next + group));
                    next += part.size();
                    parts.add(part);
                    int rate = (int) Math.ceil(shown);
                    waiting.add(pool.submit(() -> {
                        Tools mine = tools.get();
                        if (mine == null) {
                            mine = new Tools();
                            mine.reader = new Avi.Reader(source);
                            mine.decoder = decoders.get();
                            mine.video = new H264(width, height, rate, qp);
                            tools.set(mine);
                            synchronized (open) {
                                open.add(mine);
                            }
                        }
                        return encode(mine, part, width, height, finished);
                    }));
                }
                Future<List<byte[]>> head = waiting.peek();
                while (!head.isDone()) {
                    percent.accept(finished.get() * 99 / shots.size());
                    Thread.sleep(50);
                }
                waiting.poll();
                List<Shot> part = parts.poll();
                List<byte[]> units;
                try {
                    units = head.get();
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof OutOfMemoryError memory) throw memory;
                    throw new IOException("A picture could not be converted", e.getCause());
                }
                for (int i = 0; i < units.size(); i++) {
                    mp4.video(units.get(i), part.get(i).duration(), i == 0);
                    videoTime += part.get(i).duration();
                }
                // Sound is kept close to its pictures in the file.
                while (soundLeft && audioTime * Mp4.CLOCK < videoTime * 48000) {
                    int n = pcm.readNBytes(block, 0, block.length);
                    if (n <= 0) {
                        soundLeft = false;
                        break;
                    }
                    Arrays.fill(block, n, block.length, (byte) 0);
                    for (int i = 0; i < samples.length; i++) {
                        samples[i] = (short) (block[i * 2] & 255 | block[i * 2 + 1] << 8);
                    }
                    mp4.audio(aac.encode(samples));
                    audioTime += Aac.FRAME;
                }
                percent.accept(finished.get() * 99 / shots.size());
            }
            // The encoder looks one frame back, so one more frame brings out the last sounds.
            if (pcm != null) {
                Arrays.fill(samples, (short) 0);
                mp4.audio(aac.encode(samples));
            }
            complete = true;
        } finally {
            pool.shutdownNow();
            if (pool.awaitTermination(30, TimeUnit.SECONDS)) {
                for (Tools t : open) {
                    t.reader.close();
                    t.decoder.close();
                }
            }
            if (!complete) Files.deleteIfExists(target);
        }
        percent.accept(100);
    }

    /** Which pictures go into the MP4 and for how long each one is shown. */
    private static List<Shot> plan(Avi.Reader reader, int maxFps) {
        int frames = reader.frames();
        double fps = reader.fps;
        List<Shot> shots = new ArrayList<>();
        int last = -1;
        long from = 0;
        boolean limit = maxFps > 0 && fps > maxFps + 0.5;
        int steps = limit ? (int) Math.max(1, Math.round(frames * maxFps / fps)) : frames;
        double rate = limit ? maxFps : fps;
        for (int n = 0; n < steps; n++) {
            int picture = reader.picture(limit ? (int) (n * fps / maxFps) : n);
            if (picture != last) {
                long now = Math.round(n * Mp4.CLOCK / rate);
                if (last >= 0) shots.add(new Shot(last, now - from));
                last = picture;
                from = now;
            }
        }
        shots.add(new Shot(last, Math.round(steps * Mp4.CLOCK / rate) - from));
        return shots;
    }

    private static List<byte[]> encode(Tools tools, List<Shot> part, int width, int height, AtomicInteger finished)
            throws IOException, InterruptedException {
        List<byte[]> units = new ArrayList<>(part.size());
        int[] cut = width == tools.reader.width ? null : new int[width * height];
        for (int i = 0; i < part.size(); i++) {
            if (Thread.interrupted()) throw new InterruptedException();
            int[] pixels = tools.decoder.decode(tools.reader.jpeg(part.get(i).picture()));
            if (pixels.length < tools.reader.width * tools.reader.height) throw new IOException("A picture has a wrong size");
            if (cut != null) {
                for (int y = 0; y < height; y++) System.arraycopy(pixels, y * tools.reader.width, cut, y * width, width);
                pixels = cut;
            }
            units.add(tools.video.encode(pixels, i == 0));
            finished.incrementAndGet();
        }
        return units;
    }
}
