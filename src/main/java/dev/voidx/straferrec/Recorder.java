package dev.voidx.straferrec;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.media.Ffmpeg;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Records exactly what is on the screen and encodes it to MP4 while you play. */
public final class Recorder {
    private static final class Frame {
        final long index;
        final NativeImage image;

        Frame(long index, NativeImage image) {
            this.index = index;
            this.image = image;
        }
    }

    private static final class Take {
        final Library.Clip clip = new Library.Clip();
        final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(6);
        Process process;
        Thread writer;
        Path part;
        int width;
        int height;
        int fps;
        long start;
        long last = -1;
        volatile long written;
        volatile boolean closing;
    }

    private String ffmpeg;
    private long armedUntil;
    private Take take;
    private volatile Thread saving;
    private volatile String message = "";
    private volatile long messageUntil;

    public boolean isRecording() { return take != null; }
    public boolean isArmed() { return armedUntil != 0; }
    public boolean isBusy() { return take != null || armedUntil != 0; }
    public boolean isSaving() { return saving != null && saving.isAlive(); }
    public long elapsedSeconds() { return take == null ? 0 : (System.nanoTime() - take.start) / 1_000_000_000L; }
    public int startsIn() { return (int) Math.max(0, (armedUntil - System.currentTimeMillis() + 999) / 1000); }
    public String message() { return System.currentTimeMillis() < messageUntil ? message : ""; }

    public void say(String text) {
        message = text;
        messageUntil = System.currentTimeMillis() + 4000;
    }

    public void toggle() {
        if (take != null) stop();
        else if (armedUntil != 0) armedUntil = 0;
        else start();
    }

    public void start() {
        if (isBusy()) return;
        ffmpeg = Ffmpeg.locate(StraferRecClient.settings.ffmpegPath);
        if (ffmpeg == null) {
            say("FFmpeg is missing: run  winget install Gyan.FFmpeg");
            return;
        }
        // The short "starting" message is over before the first frame is taken.
        armedUntil = System.currentTimeMillis() + (StraferRecClient.settings.countdown ? 3000 : 1200);
        messageUntil = 0;
    }

    /** Called on the render thread after each frame is drawn. */
    public void frame() {
        if (armedUntil != 0) {
            if (System.currentTimeMillis() < armedUntil) return;
            armedUntil = 0;
            begin();
            return;
        }
        Take t = take;
        if (t == null) return;
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        if (target.width != t.width || target.height != t.height || !t.process.isAlive()) {
            stop();
            return;
        }
        long index = (System.nanoTime() - t.start) * t.fps / 1_000_000_000L;
        if (index <= t.last || t.queue.remainingCapacity() < 2) return;
        t.last = index;
        Screenshot.takeScreenshot(target, image -> {
            if (t.closing || !t.queue.offer(new Frame(index, image))) image.close();
        });
    }

    private void begin() {
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        Settings settings = StraferRecClient.settings;
        Take t = new Take();
        t.width = target.width;
        t.height = target.height;
        t.fps = settings.fps;
        t.clip.id = Library.newId();
        t.clip.created = System.currentTimeMillis();
        Library.folders();
        t.part = Library.WORK.resolve(t.clip.id + ".mp4");
        String scale = settings.height == 0 || settings.height >= t.height
                ? "scale=trunc(iw/2)*2:trunc(ih/2)*2" : "scale=-2:" + settings.height;
        List<String> command = new ArrayList<>(List.of(ffmpeg, "-y",
                "-f", "rawvideo", "-pix_fmt", "bgra", "-s", t.width + "x" + t.height,
                "-r", Integer.toString(t.fps), "-i", "-",
                "-vf", scale, "-c:v", "libx264", "-preset", "ultrafast",
                "-crf", settings.quality == 0 ? "28" : settings.quality == 1 ? "22" : "17",
                "-pix_fmt", "yuv420p", "-movflags", "+faststart", t.part.toString()));
        t.clip.height = settings.height == 0 || settings.height >= t.height ? t.height / 2 * 2 : settings.height;
        t.clip.width = (int) Math.round(t.width * (t.clip.height / (double) t.height)) / 2 * 2;
        try {
            t.process = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(Library.WORK.resolve("record.log").toFile()).start();
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not start FFmpeg", e);
            say("Could not start recording");
            return;
        }
        t.writer = new Thread(() -> write(t), "strafer-rec-writer");
        t.writer.start();
        t.start = System.nanoTime();
        take = t;
    }

    private void write(Take t) {
        try (OutputStream out = t.process.getOutputStream()) {
            ByteBuffer buffer = ByteBuffer.allocate(t.width * t.height * 4).order(ByteOrder.LITTLE_ENDIAN);
            while (!t.closing || !t.queue.isEmpty()) {
                Frame frame = t.queue.poll(50, TimeUnit.MILLISECONDS);
                if (frame == null) continue;
                try (NativeImage image = frame.image) {
                    buffer.clear();
                    buffer.asIntBuffer().put(image.getPixels());
                }
                // Repeat the picture if frames were skipped, so the video keeps real speed.
                while (t.written <= frame.index) {
                    out.write(buffer.array());
                    t.written++;
                }
            }
        } catch (IOException e) {
            StraferRecClient.LOG.error("Writing video failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void stop() {
        armedUntil = 0;
        Take t = take;
        if (t == null) return;
        take = null;
        t.closing = true;
        String tool = ffmpeg;
        Thread thread = new Thread(() -> finish(tool, t), "strafer-rec-save");
        saving = thread;
        thread.start();
    }

    private void finish(String tool, Take t) {
        try {
            t.writer.join(15000);
            if (!t.process.waitFor(60, TimeUnit.SECONDS)) t.process.destroyForcibly().waitFor();
            if (t.process.exitValue() != 0 || t.written == 0) {
                say("Video was not saved (see strafer_rec/work/record.log)");
                return;
            }
            Files.move(t.part, t.clip.video(), StandardCopyOption.REPLACE_EXISTING);
            t.clip.seconds = t.written / (double) t.fps;
            Library.save(t.clip);
            try {
                Ffmpeg.thumbnail(tool, t.clip.video(), t.clip.thumb(), t.clip.seconds / 3, Library.WORK.resolve("thumb.log"));
            } catch (IOException e) {
                StraferRecClient.LOG.warn("No thumbnail", e);
            }
            say("Video saved");
        } catch (IOException e) {
            StraferRecClient.LOG.error("Saving failed", e);
            say("Video was not saved");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void shutdown() {
        stop();
        Thread thread = saving;
        if (thread == null) return;
        try {
            thread.join(30000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
