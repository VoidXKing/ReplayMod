package dev.voidx.straferrec;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.engine.Capture;
import dev.voidx.straferrec.engine.Jpeg;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Mixer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Records what is on the screen, with game sound and the mouse pointer, into an AVI video.
 * Needs no other programs, so it works the same on computers and phones.
 */
public final class Recorder {
    private static final class Frame {
        long index;
        ByteBuffer pixels;
        boolean cursor;
        double cursorX; // 0..1
        double cursorY;
    }

    private static final class Take {
        final Library.Clip clip = new Library.Clip();
        // A few pictures are all the memory a recording needs: one per compressing thread and
        // some on their way from the graphics card.
        final int threads = encoderThreads();
        final BlockingQueue<ByteBuffer> free = new ArrayBlockingQueue<>(threads + 3);
        final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(threads + 3);
        long pictures;
        final List<ByteBuffer> all = new ArrayList<>();
        Capture capture;
        Avi.Writer avi;
        Thread writer;
        Path part;
        int width;
        int height;
        int fps;
        int quality;
        long start;
        long last = -1;
        volatile long written;
        volatile long lengthFrames;
        volatile boolean closing;
        volatile int brightest;
        boolean full;
        String graphics;
    }

    /** A picture being compressed on another core. */
    private record Pending(long index, Future<byte[]> jpeg) {}

    private static int encoderThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        if (Settings.phone()) return cores >= 4 ? 2 : 1;
        return Math.max(1, Math.min(4, cores - 2));
    }

    private long armedUntil;
    private Take take;
    private volatile Thread saving;
    private volatile String message = "";
    private volatile long messageUntil;
    private long captureNanos;
    private long captures;
    public boolean isRecording() { return take != null; }
    public boolean isArmed() { return armedUntil != 0; }
    public boolean isBusy() { return take != null || armedUntil != 0; }
    public boolean isSaving() { return saving != null && saving.isAlive(); }
    public int startsIn() { return (int) Math.max(0, (armedUntil - System.currentTimeMillis() + 999) / 1000); }
    public String message() { return System.currentTimeMillis() < messageUntil ? message : ""; }

    /** Average time the game spends per captured picture, in milliseconds. */
    public double captureMillis() { return captures == 0 ? 0 : captureNanos / 1e6 / captures; }

    public double seconds() {
        Take t = take;
        return t == null ? 0 : (System.nanoTime() - t.start) / 1e9;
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
        // The short "starting" message is over before the first frame is taken.
        armedUntil = System.currentTimeMillis() + (StraferRecClient.settings.countdown ? 3000 : 1200);
        messageUntil = 0;
    }

    /** Called on the render thread after each frame is drawn. */
    public void frame() {
        // Normally pictures are taken in shown(); a minimised window never gets that far.
        if (minimised()) capture(true);
    }

    /** Called on the render thread when the frame has reached the window, before it is shown. */
    public void shown() {
        if (!minimised()) capture(false);
    }

    private static boolean minimised() {
        return GLFW.glfwGetWindowAttrib(Minecraft.getInstance().getWindow().handle(), GLFW.GLFW_ICONIFIED) != 0;
    }

    private void capture(boolean minimised) {
        if (armedUntil != 0) {
            if (System.currentTimeMillis() < armedUntil) return;
            armedUntil = 0;
            begin();
            return;
        }
        Take t = take;
        if (t == null) return;
        t.capture.poll();
        double now = seconds() * t.fps;
        long index = (long) now;
        // A game running about as fast as the video arrives a little early now and then. Such a
        // picture counts for the next place, otherwise the video stutters.
        if (index <= t.last && now > t.last + 0.75) index = t.last + 1;
        // Most game frames cost nothing: a picture is only taken at the video's frame rate.
        if (index <= t.last || t.free.isEmpty()) return;
        long before = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        Frame frame = new Frame();
        frame.index = index;
        frame.cursor = StraferRecClient.settings.pointer && !mc.mouseHandler.isMouseGrabbed();
        frame.cursorX = mc.mouseHandler.xpos() / Math.max(1, mc.getWindow().getScreenWidth());
        frame.cursorY = mc.mouseHandler.ypos() / Math.max(1, mc.getWindow().getScreenHeight());
        // Any window size is scaled into the video, so resizing never stops the recording.
        RenderTarget screen = mc.getMainRenderTarget();
        Consumer<ByteBuffer> done = pixels -> {
            frame.pixels = pixels;
            if (t.closing || !t.queue.offer(frame)) t.free.offer(pixels);
        };
        if (t.capture.take(screen, mc.getWindow().getWidth(), mc.getWindow().getHeight(), minimised,
                t.free::poll, done)) {
            t.last = index;
            t.pictures++;
        }
        captureNanos += System.nanoTime() - before;
        captures++;
    }

    private void begin() {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget screen = mc.getMainRenderTarget();
        Settings settings = StraferRecClient.settings;
        Take t = new Take();
        t.clip.id = Library.newId();
        t.clip.created = System.currentTimeMillis();
        t.clip.ext = "avi";
        t.fps = settings.fps();
        t.graphics = GL11.glGetString(GL11.GL_RENDERER) + " / OpenGL " + GL11.glGetString(GL11.GL_VERSION);
        t.quality = Jpeg.quality(settings.quality);
        int height = Math.min(settings.height(), screen.height) & ~3;
        int width = (int) Math.round(screen.width * (height / (double) screen.height)) & ~3;
        t.width = t.clip.width = Math.max(16, width);
        t.height = t.clip.height = Math.max(16, height);
        Library.folders();
        t.part = Library.WORK.resolve(t.clip.id + ".avi");
        try {
            t.capture = new Capture(t.width, t.height);
            t.avi = new Avi.Writer(t.part, t.width, t.height, t.fps);
        } catch (IOException | RuntimeException e) {
            StraferRecClient.LOG.error("Could not start recording", e);
            if (t.capture != null) t.capture.close();
            say("Could not start recording");
            return;
        }
        for (int i = 0; i < t.threads + 3; i++) {
            ByteBuffer b = MemoryUtil.memAlloc(t.width * t.height * 4);
            t.all.add(b);
            t.free.add(b);
        }
        captureNanos = 0;
        captures = 0;
        t.writer = new Thread(() -> write(t), "strafer-rec-writer");
        // The game always goes first.
        t.writer.setPriority(Thread.NORM_PRIORITY - 2);
        t.writer.start();
        t.start = System.nanoTime();
        take = t;
        StraferRecClient.audio.begin();
    }

    /** Compresses pictures on several cores and writes them in the order they were taken. */
    private void write(Take t) {
        ExecutorService pool = Executors.newFixedThreadPool(t.threads, task -> {
            Thread thread = new Thread(task, "strafer-rec-jpeg");
            thread.setPriority(Thread.NORM_PRIORITY - 2);
            thread.setDaemon(true);
            return thread;
        });
        List<Jpeg> encoders = Collections.synchronizedList(new ArrayList<>());
        ThreadLocal<Jpeg> encoder = ThreadLocal.withInitial(() -> {
            Jpeg jpeg = new Jpeg();
            encoders.add(jpeg);
            return jpeg;
        });
        ArrayDeque<Pending> pending = new ArrayDeque<>();
        boolean thumbnail = false;
        try {
            while (!t.closing || !t.queue.isEmpty() || !pending.isEmpty()) {
                Frame frame = t.queue.poll(pending.isEmpty() ? 50 : 2, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    // The picture about one second in is the one shown in the list.
                    boolean keep = !thumbnail && frame.index >= t.fps - 1;
                    thumbnail |= keep;
                    boolean cover = !thumbnail && pending.isEmpty() && t.written == 0;
                    pending.add(new Pending(frame.index, pool.submit(() -> compress(t, frame, encoder.get(), keep || cover))));
                }
                while (!pending.isEmpty() && (pending.peek().jpeg().isDone() || t.closing && t.queue.isEmpty())) {
                    append(t, pending.poll());
                }
            }
            // The screen may have stood still at the end (minimised window).
            while (t.written > 0 && t.written < t.lengthFrames) {
                t.avi.repeat();
                t.written++;
            }
        } catch (IOException | ExecutionException e) {
            StraferRecClient.LOG.error("Writing video failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdown();
            try {
                if (pool.awaitTermination(10, TimeUnit.SECONDS)) encoders.forEach(Jpeg::close);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static byte[] compress(Take t, Frame frame, Jpeg jpeg, boolean keepThumbnail) throws IOException {
        ByteBuffer pixels = frame.pixels;
        int lit = Capture.lit(pixels);
        synchronized (t) {
            t.brightest = Math.max(t.brightest, lit);
        }
        if (frame.cursor) {
            pointer(MemoryUtil.memAddress(pixels, 0), t.width, t.height,
                    frame.cursorX * t.width, frame.cursorY * t.height);
        }
        if (keepThumbnail) {
            synchronized (t.clip) {
                thumbnail(pixels, t.width, t.height, t.clip.thumb());
            }
        }
        ByteBuffer out = jpeg.encode(pixels, t.width, t.height, t.quality);
        byte[] bytes = new byte[out.remaining()];
        out.get(bytes);
        t.free.offer(pixels);
        return bytes;
    }

    private void append(Take t, Pending next) throws IOException, InterruptedException, ExecutionException {
        byte[] jpeg = next.jpeg().get();
        // Repeat a picture for skipped moments, so the video keeps real speed. A video
        // must not start with a repeat, so the first picture also covers what came before.
        boolean first = t.written == 0;
        while (!first && t.written < next.index()) {
            t.avi.repeat();
            t.written++;
        }
        t.avi.frame(ByteBuffer.wrap(jpeg));
        t.written++;
        while (first && t.written <= next.index()) {
            t.avi.repeat();
            t.written++;
        }
        // AVI files must stay below 2 GB.
        if (t.avi.bytes() > 1_700_000_000L && !t.full) {
            // One file cannot grow further: carry on in a new one.
            t.full = true;
            Minecraft.getInstance().execute(() -> {
                if (take != t) return;
                stop();
                begin();
            });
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
        int size = Math.max(1, height / 360);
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

    /** A small text file that tells what happened, for when a video looks wrong. */
    private void report(Take t) {
        List<String> lines = new ArrayList<>();
        FabricLoader loader = FabricLoader.getInstance();
        lines.add("Strafer REC " + version());
        lines.add("video " + t.width + "x" + t.height + " at " + t.fps + " fps, " + t.written + " pictures, brightest "
                + t.brightest + "% lit");
        lines.add(t.pictures + " different pictures on " + t.threads + " threads");
        lines.add(t.graphics);
        lines.addAll(t.capture.report());
        lines.add("mods: " + loader.getAllMods().stream().map(m -> m.getMetadata().getId())
                .filter(id -> !id.startsWith("fabric-")).sorted().collect(Collectors.joining(", ")));
        lines.forEach(line -> StraferRecClient.LOG.info("capture: {}", line));
        try {
            Files.write(Library.ROOT.resolve("capture-report.txt"), lines);
        } catch (IOException e) {
            StraferRecClient.LOG.warn("Report not written", e);
        }
    }

    public static String version() {
        return FabricLoader.getInstance().getModContainer("strafer_rec")
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    public void stop() {
        armedUntil = 0;
        Take t = take;
        if (t == null) return;
        t.lengthFrames = (long) (seconds() * t.fps);
        List<Mixer.Event> sounds = StraferRecClient.audio.end();
        take = null;
        t.closing = true;
        t.capture.close();
        Thread previous = saving;
        Thread thread = new Thread(() -> {
            try {
                if (previous != null) previous.join();
                finish(t, sounds);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "strafer-rec-save");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        saving = thread;
        thread.start();
    }

    private void finish(Take t, List<Mixer.Event> sounds) throws InterruptedException {
        Path wav = Library.WORK.resolve(t.clip.id + ".wav");
        try {
            t.writer.join(60000);
            if (t.written == 0) {
                t.avi.close();
                say("Video was too short");
                return;
            }
            t.clip.seconds = t.written / (double) t.fps;
            if (!sounds.isEmpty() && StraferRecClient.settings.gameSound) {
                try {
                    Mixer.mix(sounds, t.clip.seconds, wav);
                    try (InputStream in = Files.newInputStream(wav)) {
                        in.skipNBytes(44);
                        t.avi.audio(in);
                    }
                } catch (IOException | RuntimeException e) {
                    StraferRecClient.LOG.error("Sound could not be added", e);
                }
            }
            t.avi.close();
            Files.move(t.part, t.clip.video(), StandardCopyOption.REPLACE_EXISTING);
            Library.save(t.clip);
            report(t);
            long real = Math.round(t.pictures / Math.max(0.001, t.clip.seconds));
            say(t.brightest == 0 ? "Video is black - send capture-report.txt"
                    : real < t.fps * 0.8 ? "Video saved, " + real + " of " + t.fps + " fps (the most your game gave)"
                    : "Video saved");
        } catch (IOException e) {
            StraferRecClient.LOG.error("Saving failed", e);
            say("Video was not saved");
        } finally {
            if (!t.writer.isAlive()) t.all.forEach(MemoryUtil::memFree);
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
