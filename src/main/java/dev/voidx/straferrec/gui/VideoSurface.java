package dev.voidx.straferrec.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.FrameStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.nio.file.Path;

/** Plays decoded frames on a texture. */
final class VideoSurface {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(StraferRecClient.MOD_ID, "video");

    private DynamicTexture texture;
    private FrameStream stream;
    private double start;
    private double speed = 1;
    private long shown;
    private long due;
    boolean playing;

    void open(String ffmpeg, Path file, double from, double rate, int look) {
        stop();
        start = from;
        speed = rate;
        shown = 0;
        due = 0;
        if (ffmpeg == null) return;
        try {
            stream = new FrameStream(ffmpeg, file, from, rate, look);
        } catch (IOException e) {
            StraferRecClient.LOG.error("Cannot play video", e);
        }
    }

    /** Position in the source file, in seconds. */
    double position() {
        return start + Math.max(0, shown - 1) * speed / FrameStream.FPS;
    }

    boolean finished() {
        return stream == null || stream.finished();
    }

    private void update() {
        if (stream == null || (!playing && shown > 0)) {
            due = 0;
            return;
        }
        long now = System.nanoTime();
        long step = 1_000_000_000L / FrameStream.FPS;
        if (due == 0) due = now;
        byte[] latest = null;
        // Catch up if the game renders slower than the video.
        for (int i = 0; i < 3 && now >= due; i++) {
            byte[] next = stream.poll();
            if (next == null) break;
            latest = next;
            shown++;
            due += step;
            if (!playing) break;
        }
        if (now - due > 500_000_000L) due = now;
        if (latest != null) upload(latest);
    }

    private void upload(byte[] rgba) {
        if (texture == null) {
            texture = new DynamicTexture(() -> "strafer_rec video",
                    new NativeImage(FrameStream.WIDTH, FrameStream.HEIGHT, false));
            Minecraft.getInstance().getTextureManager().register(ID, texture);
        }
        NativeImage image = texture.getPixels();
        int i = 0;
        for (int y = 0; y < FrameStream.HEIGHT; y++) {
            for (int x = 0; x < FrameStream.WIDTH; x++, i += 4) {
                image.setPixel(x, y, 0xFF000000 | (rgba[i] & 255) << 16 | (rgba[i + 1] & 255) << 8 | (rgba[i + 2] & 255));
            }
        }
        texture.upload();
    }

    /** Draws the video as large as fits, returning {x, y, width, height}. */
    int[] render(GuiGraphics g, int x, int y, int width, int height) {
        update();
        int w = Math.min(width, height * 16 / 9);
        int h = w * 9 / 16;
        int left = x + (width - w) / 2;
        int top = y + (height - h) / 2;
        g.fill(left, top, left + w, top + h, 0xFF000000);
        if (texture != null) {
            g.blit(RenderPipelines.GUI_TEXTURED, ID, left, top, 0f, 0f, w, h,
                    FrameStream.WIDTH, FrameStream.HEIGHT, FrameStream.WIDTH, FrameStream.HEIGHT);
        }
        return new int[]{left, top, w, h};
    }

    void stop() {
        playing = false;
        if (stream != null) stream.close();
        stream = null;
    }

    void release() {
        stop();
        if (texture != null) Minecraft.getInstance().getTextureManager().release(ID);
        texture = null;
    }
}
