package dev.voidx.straferrec;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Ffmpeg;
import dev.voidx.straferrec.media.Mixer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.stb.STBIWriteCallback;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Records what is on the screen, with game sound and the mouse pointer.
 * With FFmpeg it writes MP4. Without it (phones) it writes a smaller AVI itself.
 */
public final class Recorder {
    private static final class Frame {
        final long index;
        final NativeImage image;
        final double cursorX;
        final double cursorY;
        final boolean cursor;

        Frame(long index, NativeImage image, boolean cursor, double cursorX, double cursorY) {
            this.index = index;
            this.image = image;
            this.cursor = cursor;
            this.cursorX = cursorX;
            this.cursorY = cursorY;
        }
    }

    private static final class Take {
        final Library.Clip clip = new Library.Clip();
        // Small queue: a full screen picture is several megabytes.
        final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(3);
        Process process;
        Avi.Writer avi;
        Thread writer;
        Path part;
        int width;
        int height;
        int fps;
        long start;
        long pausedAt;
        long pausedTotal;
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
    public boolean isPaused() { return take != null && take.pausedAt != 0; }
    public boolean isArmed() { return armedUntil != 0; }
    public boolean isBusy() { return take != null || armedUntil != 0; }
    public boolean isSaving() { return saving != null && saving.isAlive(); }
    public int startsIn() { return (int) Math.max(0, (armedUntil - System.currentTimeMillis() + 999) / 1000); }
    public String message() { return System.currentTimeMillis() < messageUntil ? message : ""; }

    /** Length of the video so far; paused time does not count. */
    public double seconds() {
        Take t = take;
        if (t == null) return 0;
        long now = t.pausedAt != 0 ? t.pausedAt : System.nanoTime();
        return (now - t.start - t.pausedTotal) / 1e9;
    }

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
        if (t.process != null && !t.process.isAlive()) {
            stop();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        RenderTarget target = mc.getMainRenderTarget();
        // A different window size pauses the video; it continues when the size is back.
        if (target.width != t.width || target.height != t.height) {
            if (t.pausedAt == 0) t.pausedAt = System.nanoTime();
            return;
        }
        if (t.pausedAt != 0) {
            t.pausedTotal += System.nanoTime() - t.pausedAt;
            t.pausedAt = 0;
        }
        long index = (long) (seconds() * t.fps);
        if (index <= t.last || t.queue.remainingCapacity() < 1) return;
        t.last = index;
        boolean cursor = !mc.mouseHandler.isMouseGrabbed();
        double x = mc.mouseHandler.xpos() * t.width / Math.max(1, mc.getWindow().getScreenWidth());
        double y = mc.mouseHandler.ypos() * t.height / Math.max(1, mc.getWindow().getScreenHeight());
        Screenshot.takeScreenshot(target, image -> {
            if (t.closing || !t.queue.offer(new Frame(index, image, cursor, x, y))) image.close();
        });
    }

    private void begin() {
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        Settings settings = StraferRecClient.settings;
        Take t = new Take();
        t.width = target.width;
        t.height = target.height;
        t.clip.id = Library.newId();
        t.clip.created = System.currentTimeMillis();
        Library.folders();
        boolean light = ffmpeg == null;
        t.clip.ext = light ? "avi" : "mp4";
        t.fps = light ? Math.min(30, settings.fps) : settings.fps;
        t.part = Library.WORK.resolve(t.clip.id + "." + t.clip.ext);
        int wanted = settings.height == 0 ? (light ? 480 : t.height) : settings.height;
        t.clip.height = Math.min(wanted, t.height) / 2 * 2;
        t.clip.width = (int) Math.round(t.width * (t.clip.height / (double) t.height)) / 2 * 2;
        try {
            if (light) {
                t.avi = new Avi.Writer(t.part, t.clip.width, t.clip.height, t.fps);
            } else {
                List<String> command = new ArrayList<>(List.of(ffmpeg, "-y",
                        "-f", "rawvideo", "-pix_fmt", "rgba", "-s", t.width + "x" + t.height,
                        "-r", Integer.toString(t.fps), "-i", "-",
                        "-vf", "scale=" + t.clip.width + ":" + t.clip.height,
                        "-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency",
                        "-crf", settings.quality == 0 ? "28" : settings.quality == 1 ? "22" : "17",
                        "-pix_fmt", "yuv420p", t.part.toString()));
                t.process = new ProcessBuilder(command).redirectErrorStream(true)
                        .redirectOutput(Library.WORK.resolve("record.log").toFile()).start();
            }
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not start recording", e);
            say("Could not start recording");
            return;
        }
        t.writer = new Thread(() -> {
            if (t.avi != null) writeLight(t, settings.quality);
            else write(t);
        }, "strafer-rec-writer");
        t.writer.start();
        t.start = System.nanoTime();
        take = t;
        StraferRecClient.audio.begin();
    }

    private void write(Take t) {
        try (OutputStream out = t.process.getOutputStream(); WritableByteChannel channel = Channels.newChannel(out)) {
            NativeImage held = null;
            try {
                while (!t.closing || !t.queue.isEmpty()) {
                    Frame frame = t.queue.poll(50, TimeUnit.MILLISECONDS);
                    if (frame == null) continue;
                    if (held != null) held.close();
                    held = frame.image;
                    long pixels = held.getPointer();
                    if (frame.cursor) pointer(pixels, t.width, t.height, frame.cursorX, frame.cursorY);
                    ByteBuffer data = MemoryUtil.memByteBuffer(pixels, t.width * t.height * 4);
                    // Repeat the picture if frames were skipped, so the video keeps real speed.
                    while (t.written <= frame.index) {
                        data.position(0);
                        while (data.hasRemaining()) channel.write(data);
                        t.written++;
                    }
                }
            } finally {
                if (held != null) held.close();
            }
        } catch (IOException e) {
            StraferRecClient.LOG.error("Writing video failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeLight(Take t, int quality) {
        int w = t.clip.width;
        int h = t.clip.height;
        ByteBuffer small = MemoryUtil.memAlloc(w * h * 4);
        ByteBuffer jpeg = MemoryUtil.memAlloc(w * h * 3 + 65536);
        try (STBIWriteCallback sink = STBIWriteCallback.create((context, data, size) ->
                jpeg.put(MemoryUtil.memByteBuffer(data, size)))) {
            boolean thumbnail = false;
            while (!t.closing || !t.queue.isEmpty()) {
                Frame frame = t.queue.poll(50, TimeUnit.MILLISECONDS);
                if (frame == null) continue;
                try (NativeImage image = frame.image) {
                    long pixels = image.getPointer();
                    if (frame.cursor) pointer(pixels, t.width, t.height, frame.cursorX, frame.cursorY);
                    for (int y = 0; y < h; y++) {
                        long row = pixels + (long) (y * t.height / h) * t.width * 4;
                        for (int x = 0; x < w; x++) {
                            small.putInt((y * w + x) * 4, MemoryUtil.memGetInt(row + (long) (x * t.width / w) * 4));
                        }
                    }
                }
                jpeg.clear();
                STBImageWrite.stbi_write_jpg_to_func(sink, 0, w, h, 4, small, quality == 0 ? 60 : quality == 1 ? 75 : 88);
                jpeg.flip();
                while (t.written < frame.index) {
                    t.avi.repeat();
                    t.written++;
                }
                t.avi.frame(jpeg);
                t.written++;
                if (!thumbnail && t.written >= t.fps) {
                    thumbnail = true;
                    thumbnail(small, w, h, t.clip.thumb());
                }
                // AVI files must stay below 2 GB.
                if (t.avi.bytes() > 1_700_000_000L) Minecraft.getInstance().execute(this::stop);
            }
            if (!thumbnail && t.written > 0) thumbnail(small, w, h, t.clip.thumb());
        } catch (IOException e) {
            StraferRecClient.LOG.error("Writing video failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            MemoryUtil.memFree(small);
            MemoryUtil.memFree(jpeg);
        }
    }

    private static void thumbnail(ByteBuffer pixels, int w, int h, Path file) throws IOException {
        try (NativeImage out = new NativeImage(192, 108, false)) {
            for (int y = 0; y < 108; y++) {
                for (int x = 0; x < 192; x++) {
                    int abgr = pixels.getInt((y * h / 108 * w + x * w / 192) * 4);
                    MemoryUtil.memPutInt(out.getPointer() + (y * 192 + x) * 4L, abgr | 0xFF000000);
                }
            }
            out.writeToFile(file);
        }
    }

    private static final String[] ARROW = {
            "X.........", "XX........", "XoX.......", "XooX......", "XoooX.....", "XooooX....", "XoooooX...",
            "XooooooX..", "XoooooooX.", "XooooXXXXX", "XooXoX....", "XoX.XoX...", "XX..XoX...", "X....XoX..",
            ".....XoX..", "......XX.."};

    /** Draws the mouse pointer into the picture; the game window never contains it. */
    private static void pointer(long pixels, int width, int height, double px, double py) {
        int size = Math.max(1, height / 480);
        for (int y = 0; y < ARROW.length * size; y++) {
            for (int x = 0; x < ARROW[0].length() * size; x++) {
                char c = ARROW[y / size].charAt(x / size);
                int tx = (int) px + x;
                int ty = (int) py + y;
                if (c == '.' || tx < 0 || ty < 0 || tx >= width || ty >= height) continue;
                MemoryUtil.memPutInt(pixels + ((long) ty * width + tx) * 4, c == 'X' ? 0xFF000000 : 0xFFFFFFFF);
            }
        }
    }

    public void stop() {
        armedUntil = 0;
        Take t = take;
        if (t == null) return;
        double length = seconds();
        List<Mixer.Event> sounds = StraferRecClient.audio.end();
        take = null;
        t.closing = true;
        String tool = ffmpeg;
        Thread previous = saving;
        Thread thread = new Thread(() -> {
            try {
                if (previous != null) previous.join();
                finish(tool, t, length, sounds);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "strafer-rec-save");
        saving = thread;
        thread.start();
    }

    private void finish(String tool, Take t, double length, List<Mixer.Event> sounds) throws InterruptedException {
        Path wav = Library.WORK.resolve(t.clip.id + ".wav");
        try {
            t.writer.join(30000);
            if (t.process != null) {
                if (!t.process.waitFor(60, TimeUnit.SECONDS)) t.process.destroyForcibly().waitFor();
                if (t.process.exitValue() != 0) t.written = 0;
            }
            if (t.written == 0) {
                if (t.avi != null) t.avi.close();
                say("Video was not saved (see strafer_rec/work/record.log)");
                return;
            }
            t.clip.seconds = t.written / (double) t.fps;
            boolean heard = !sounds.isEmpty();
            if (heard) {
                try {
                    Mixer.mix(sounds, t.clip.seconds, wav);
                } catch (IOException | RuntimeException e) {
                    StraferRecClient.LOG.error("Sound could not be added", e);
                    heard = false;
                }
            }
            if (t.avi != null) {
                if (heard) {
                    try (InputStream in = Files.newInputStream(wav)) {
                        in.skipNBytes(44);
                        t.avi.audio(in);
                    }
                }
                t.avi.close();
                Files.move(t.part, t.clip.video(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                List<String> command = new ArrayList<>(List.of(tool, "-y", "-nostdin", "-i", t.part.toString()));
                if (heard) command.addAll(List.of("-i", wav.toString(), "-c:a", "aac", "-b:a", "160k"));
                command.addAll(List.of("-c:v", "copy", "-movflags", "+faststart", t.clip.video().toString()));
                Ffmpeg.run(command, Library.WORK.resolve("mux.log"));
                Files.delete(t.part);
                try {
                    Ffmpeg.thumbnail(tool, t.clip.video(), t.clip.thumb(), t.clip.seconds / 3,
                            Library.WORK.resolve("thumb.log"));
                } catch (IOException e) {
                    StraferRecClient.LOG.warn("No thumbnail", e);
                }
            }
            Library.save(t.clip);
            say("Video saved");
        } catch (IOException e) {
            StraferRecClient.LOG.error("Saving failed", e);
            say("Video was not saved");
        } finally {
            try {
                Files.deleteIfExists(wav);
            } catch (IOException e) {
                StraferRecClient.LOG.warn("Temporary sound file left behind", e);
            }
        }
    }

    public void shutdown() {
        stop();
        Thread thread = saving;
        if (thread == null) return;
        try {
            thread.join(60000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
