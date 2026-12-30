package dev.voidx.straferrec.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Composer;
import dev.voidx.straferrec.engine.Jpeg;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.media.Project;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Shows video pictures on a texture. All decoding happens on a background thread, so the
 * game keeps its frame rate; slow devices simply show fewer pictures.
 */
final class VideoSurface {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(StraferRecClient.MOD_ID, "video");

    /** Something that can draw the picture for a time. Used by one thread only. */
    private interface Source {
        /** Null when nothing changed. */
        Jpeg.Picture draw(double time) throws IOException;

        void close();
    }

    private interface Opener {
        Source open() throws IOException;
    }

    private final Object lock = new Object();
    private Opener next;
    private double wanted;
    private boolean dirty;
    private int generation; // a worker stops when this moves on
    private int[] front;
    private int frontWidth;
    private int frontHeight;
    private boolean fresh;
    private Thread thread;
    private DynamicTexture texture;

    /** A plain video file. */
    void video(Path file) {
        use(() -> {
            Avi.Reader reader = new Avi.Reader(file);
            Jpeg jpeg = new Jpeg();
            return new Source() {
                private int shown = -1;
                private Jpeg.Picture picture;

                @Override
                public Jpeg.Picture draw(double time) throws IOException {
                    int index = reader.picture((int) (time * reader.fps));
                    if (index == shown) return null;
                    shown = index;
                    picture = jpeg.decode(reader.jpeg(index), picture);
                    return picture;
                }

                @Override
                public void close() {
                    jpeg.close();
                    try {
                        reader.close();
                    } catch (IOException e) {
                        StraferRecClient.LOG.warn("Could not close video", e);
                    }
                }
            };
        });
    }

    /** An edit with its effects. Pass a copy that is not changed afterwards. */
    void edit(Project copy, int width, int height, Effects.Font font) {
        use(() -> {
            Composer composer = new Composer(copy, width, height, font);
            return new Source() {
                @Override
                public Jpeg.Picture draw(double time) throws IOException {
                    return new Jpeg.Picture(width, height, composer.frame(time));
                }

                @Override
                public void close() {
                    composer.close();
                }
            };
        });
    }

    private void use(Opener opener) {
        synchronized (lock) {
            next = opener;
            dirty = true;
            lock.notifyAll();
        }
        if (thread == null || !thread.isAlive()) {
            int mine;
            synchronized (lock) {
                mine = generation;
            }
            thread = new Thread(() -> work(mine), "strafer-rec-video");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            thread.start();
        }
    }

    /** Asks for the picture at this time. */
    void show(double time) {
        synchronized (lock) {
            if (time == wanted) return;
            wanted = time;
            dirty = true;
            lock.notifyAll();
        }
    }

    private void work(int mine) {
        Source source = null;
        try {
            while (true) {
                Opener opener;
                double time;
                synchronized (lock) {
                    while (!dirty && mine == generation) lock.wait();
                    if (mine != generation) break;
                    opener = next;
                    next = null;
                    time = wanted;
                    dirty = false;
                }
                try {
                    if (opener != null) {
                        if (source != null) source.close();
                        source = null;
                        source = opener.open();
                    }
                    if (source == null) continue;
                    Jpeg.Picture p = source.draw(time);
                    if (p == null) continue;
                    synchronized (lock) {
                        if (front == null || front.length != p.pixels.length) front = new int[p.pixels.length];
                        System.arraycopy(p.pixels, 0, front, 0, front.length);
                        frontWidth = p.width;
                        frontHeight = p.height;
                        fresh = true;
                    }
                } catch (IOException | RuntimeException e) {
                    StraferRecClient.LOG.error("Cannot show video", e);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (source != null) source.close();
        }
    }

    /** Draws the video as large as fits, returning {x, y, width, height}. */
    int[] render(GuiGraphics g, int x, int y, int width, int height) {
        synchronized (lock) {
            if (fresh) {
                fresh = false;
                if (texture == null || texture.getPixels().getWidth() != frontWidth
                        || texture.getPixels().getHeight() != frontHeight) {
                    if (texture != null) Minecraft.getInstance().getTextureManager().release(ID);
                    texture = new DynamicTexture(() -> "strafer_rec video",
                            new NativeImage(frontWidth, frontHeight, false));
                    Minecraft.getInstance().getTextureManager().register(ID, texture);
                }
                MemoryUtil.memIntBuffer(texture.getPixels().getPointer(), front.length).put(front);
                texture.upload();
            }
        }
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

    void release() {
        synchronized (lock) {
            generation++;
            fresh = false;
            lock.notifyAll();
        }
        thread = null;
        if (texture != null) Minecraft.getInstance().getTextureManager().release(ID);
        texture = null;
    }
}
