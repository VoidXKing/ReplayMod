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
import java.util.function.IntConsumer;

/** Writes an edit to a new video. Runs entirely inside the game. */
public final class Export {
    private Export() {}

    public static void run(Project p, int width, int height, Effects.Font font, Path work, Path output,
                           IntConsumer percent) throws IOException, InterruptedException {
        if (p.segments.isEmpty()) throw new IOException("Nothing to export");
        Files.createDirectories(work);
        Path part = work.resolve("export.part.avi");
        Path wav = work.resolve("export.wav");
        double total = p.duration();
        int count = (int) Math.max(1, Math.round(total * p.fps));
        ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4);
        try (Composer composer = new Composer(p, width, height, font); Jpeg jpeg = new Jpeg();
             Avi.Writer writer = new Avi.Writer(part, width, height, p.fps)) {
            byte[] last = null;
            for (int n = 0; n < count; n++) {
                if (Thread.interrupted()) throw new InterruptedException();
                double time = n / (double) p.fps;
                byte[] same = composer.untouched(time);
                if (same != null) {
                    if (java.util.Arrays.equals(same, last)) writer.repeat();
                    else writer.frame(ByteBuffer.wrap(same));
                    last = same;
                } else {
                    last = null;
                    pixels.clear();
                    pixels.asIntBuffer().put(composer.frame(time));
                    writer.frame(jpeg.encode(pixels, width, height, Jpeg.quality(p.quality)));
                }
                if (writer.bytes() > 1_700_000_000L) throw new IOException("Video is too long (over 1.7 GB)");
                percent.accept(n * 90 / count);
            }
            if (Sounds.mix(p, wav)) {
                try (InputStream in = Files.newInputStream(wav)) {
                    in.skipNBytes(44);
                    writer.audio(in);
                }
            }
        } finally {
            MemoryUtil.memFree(pixels);
            Files.deleteIfExists(wav);
        }
        Files.move(part, output, StandardCopyOption.REPLACE_EXISTING);
        percent.accept(100);
    }
}
