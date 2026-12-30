package dev.voidx.straferrec.media;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** Decodes a video into RGBA frames for the in-game player. */
public final class FrameStream implements AutoCloseable {
    public static final int WIDTH = 640;
    public static final int HEIGHT = 360;
    public static final int FPS = 30;

    private final Process process;
    private final Thread reader;
    private final BlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(4);
    private volatile boolean ended;

    public FrameStream(String ffmpeg, Path file, double start, double speed, int look, int shader) throws IOException {
        String filter = "setpts=(PTS-STARTPTS)/" + Filters.number(speed) + Filters.look(look) + Filters.shader(shader, 0)
                + ",scale=" + WIDTH + ":" + HEIGHT + ":force_original_aspect_ratio=decrease,pad="
                + WIDTH + ":" + HEIGHT + ":(ow-iw)/2:(oh-ih)/2,fps=" + FPS;
        process = new ProcessBuilder(ffmpeg, "-nostdin", "-loglevel", "quiet", "-ss", Filters.number(start),
                "-i", file.toString(), "-an", "-vf", filter, "-f", "rawvideo", "-pix_fmt", "rgba", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        reader = new Thread(() -> {
            try (DataInputStream in = new DataInputStream(process.getInputStream())) {
                while (!Thread.currentThread().isInterrupted()) {
                    byte[] frame = new byte[WIDTH * HEIGHT * 4];
                    in.readFully(frame);
                    frames.put(frame);
                }
            } catch (IOException | InterruptedException e) {
                // End of video, or the player was closed.
            } finally {
                ended = true;
            }
        }, "strafer-rec-decoder");
        reader.setDaemon(true);
        reader.start();
    }

    /** Next frame, or null if none is ready yet. */
    public byte[] poll() {
        return frames.poll();
    }

    public boolean finished() {
        return ended && frames.isEmpty();
    }

    @Override
    public void close() {
        reader.interrupt();
        process.destroyForcibly();
    }
}
