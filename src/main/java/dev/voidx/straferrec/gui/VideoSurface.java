package dev.voidx.straferrec.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.FrameStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;

/** Plays decoded frames on a texture. */
final class VideoSurface {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(StraferRecClient.MOD_ID, "video");

    private DynamicTexture texture;
    private FrameStream stream;
    private Avi.Reader avi;
    private Path aviFile;
    private long clock;
    private double played;
    private int picture = -1;
    private double start;
    private double speed = 1;
    private long shown;
    private long due;
    boolean playing;

    void open(String ffmpeg, Path file, double from, double rate, int look, int shader) {
        stop();
        start = from;
        speed = rate;
        shown = 0;
        due = 0;
        clock = 0;
        played = 0;
        picture = -1;
        try {
            if (ffmpeg != null) {
                avi = null;
                stream = new FrameStream(ffmpeg, file, from, rate, look, shader);
            } else if (file.toString().endsWith(".avi")) {
                if (avi == null || !file.equals(aviFile)) {
                    if (avi != null) avi.close();
                    avi = new Avi.Reader(file);
                    aviFile = file;
                }
            }
        } catch (IOException e) {
            StraferRecClient.LOG.error("Cannot play video", e);
        }
    }

    /** True when playing without FFmpeg. */
    Avi.Reader light() {
        return stream == null ? avi : null;
    }

    /** Position in the source file, in seconds. */
    double position() {
        if (light() != null) return start + played * speed;
        return start + Math.max(0, shown - 1) * speed / FrameStream.FPS;
    }

    boolean finished() {
        if (stream != null) return stream.finished();
        return avi == null || position() >= avi.frames() / avi.fps;
    }

    private void update() {
        long now = System.nanoTime();
        if (light() != null) {
            if (playing && clock != 0) played += (now - clock) / 1e9;
            clock = now;
            showPicture();
            return;
        }
        if (stream == null || (!playing && shown > 0)) {
            due = 0;
            return;
        }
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
        if (latest != null) {
            prepare(FrameStream.WIDTH, FrameStream.HEIGHT);
            MemoryUtil.memByteBuffer(texture.getPixels().getPointer(), latest.length).put(latest);
            texture.upload();
        }
    }

    private void showPicture() {
        int wanted = avi.picture((int) (position() * avi.fps));
        if (wanted == picture) return;
        picture = wanted;
        ByteBuffer data = null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            byte[] jpeg = avi.jpeg(wanted);
            data = MemoryUtil.memAlloc(jpeg.length);
            data.put(jpeg).flip();
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(data, w, h, stack.mallocInt(1), 4);
            if (pixels == null) return;
            prepare(w.get(0), h.get(0));
            MemoryUtil.memCopy(MemoryUtil.memAddress(pixels), texture.getPixels().getPointer(), pixels.remaining());
            texture.upload();
            STBImage.stbi_image_free(pixels);
        } catch (IOException e) {
            StraferRecClient.LOG.warn("Bad picture", e);
        } finally {
            if (data != null) MemoryUtil.memFree(data);
        }
    }

    private void prepare(int width, int height) {
        if (texture != null && texture.getPixels().getWidth() == width && texture.getPixels().getHeight() == height) return;
        if (texture != null) Minecraft.getInstance().getTextureManager().release(ID);
        texture = new DynamicTexture(() -> "strafer_rec video", new NativeImage(width, height, false));
        Minecraft.getInstance().getTextureManager().register(ID, texture);
    }

    /** Draws the video as large as fits, returning {x, y, width, height}. */
    int[] render(GuiGraphics g, int x, int y, int width, int height) {
        update();
        int tw = texture == null ? 16 : texture.getPixels().getWidth();
        int th = texture == null ? 9 : texture.getPixels().getHeight();
        int w = Math.min(width, height * tw / th);
        int h = w * th / tw;
        int left = x + (width - w) / 2;
        int top = y + (height - h) / 2;
        g.fill(left, top, left + w, top + h, 0xFF000000);
        if (texture != null) {
            g.blit(RenderPipelines.GUI_TEXTURED, ID, left, top, 0f, 0f, w, h, tw, th, tw, th);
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
        if (avi != null) {
            try {
                avi.close();
            } catch (IOException e) {
                StraferRecClient.LOG.warn("Could not close video", e);
            }
            avi = null;
        }
        if (texture != null) Minecraft.getInstance().getTextureManager().release(ID);
        texture = null;
    }
}
