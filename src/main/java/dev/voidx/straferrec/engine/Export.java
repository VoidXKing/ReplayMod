package dev.voidx.straferrec.engine;

import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.media.Project;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/** Writes an edit to a new video. Runs entirely inside the game. */
public final class Export {
    private Export() {}

    /** One picture on its way into the file: repeat, ready bytes, or still being encoded. */
    private record Step(byte[] ready, Future<byte[]> encoding) {}

    public static void run(Project p, int width, int height, Effects.Font font, Path work, Path output,
                           IntConsumer percent) throws IOException, InterruptedException {
        if (p.segments.isEmpty()) throw new IOException("Nothing to export");
        Files.createDirectories(work);
        Path part = work.resolve("export.part.avi");
        Path wav = work.resolve("export.wav");
        double total = p.duration();
        int count = (int) Math.max(1, Math.round(total * p.fps));
        int quality = Jpeg.quality(p.quality);
        // Effects are drawn here; the slower compression runs on other cores. Phones keep it small.
        int workers = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() - 2));
        ArrayBlockingQueue<ByteBuffer> buffers = new ArrayBlockingQueue<>(workers + 1);
        for (int i = 0; i <= workers; i++) buffers.add(MemoryUtil.memAlloc(width * height * 4));
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        ThreadLocal<Jpeg> encoders = ThreadLocal.withInitial(Jpeg::new);
        ArrayDeque<Step> waiting = new ArrayDeque<>();
        try (Composer composer = new Composer(p, width, height, font);
             Avi.Writer writer = new Avi.Writer(part, width, height, p.fps)) {
            byte[] last = null;
            for (int n = 0; n < count; n++) {
                if (Thread.interrupted()) throw new InterruptedException();
                double time = n / (double) p.fps;
                byte[] same = composer.untouched(time);
                if (same != null) {
                    waiting.add(new Step(Arrays.equals(same, last) ? null : same, null));
                    last = same;
                } else {
                    last = null;
                    int[] picture = composer.frame(time);
                    ByteBuffer pixels = buffers.take();
                    pixels.clear();
                    pixels.asIntBuffer().put(picture);
                    waiting.add(new Step(null, pool.submit(() -> {
                        ByteBuffer jpeg = encoders.get().encode(pixels, width, height, quality);
                        byte[] bytes = new byte[jpeg.remaining()];
                        jpeg.get(bytes);
                        buffers.add(pixels);
                        return bytes;
                    })));
                }
                while (waiting.size() > workers) write(writer, waiting.poll());
                percent.accept(n * 92 / count);
            }
            while (!waiting.isEmpty()) write(writer, waiting.poll());
            if (Sounds.mix(p, wav)) {
                try (InputStream in = Files.newInputStream(wav)) {
                    in.skipNBytes(44);
                    writer.audio(in);
                }
            }
        } catch (InterruptedException | IOException e) {
            Files.deleteIfExists(part);
            throw e;
        } finally {
            pool.shutdown();
            // The pictures are freed only when no thread can still be reading them.
            if (pool.awaitTermination(30, TimeUnit.SECONDS)) buffers.forEach(MemoryUtil::memFree);
            Files.deleteIfExists(wav);
        }
        Files.move(part, output, StandardCopyOption.REPLACE_EXISTING);
        percent.accept(100);
    }

    private static void write(Avi.Writer writer, Step step) throws IOException, InterruptedException {
        if (step.encoding != null) {
            try {
                writer.frame(ByteBuffer.wrap(step.encoding.get()));
            } catch (ExecutionException e) {
                throw new IOException("A picture could not be compressed", e.getCause());
            }
        } else if (step.ready != null) {
            writer.frame(ByteBuffer.wrap(step.ready));
        } else {
            writer.repeat();
        }
        if (writer.bytes() > 1_700_000_000L) throw new IOException("Video is too long (over 1.7 GB)");
    }
}
