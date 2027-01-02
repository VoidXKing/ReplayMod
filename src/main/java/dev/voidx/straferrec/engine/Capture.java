package dev.voidx.straferrec.engine;

import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Gets pictures of the screen with plain OpenGL. Graphics drivers and other mods differ, so it
 * does not trust one way: at the start it looks which source really holds a picture (the window,
 * or the game's own image) and whether the fast background read works. Render thread only.
 */
public final class Capture {
    private static final int SLOTS = 6;
    private static final int WINDOW = 0;
    private static final int GAME = 1;
    private static final String[] NAMES = {"window", "game image"};

    /** For the in-game test: 1 = the window reads black, 2 = the background read is black. */
    public static int testBroken;

    private static final class Slot {
        int buffer;
        long fence;
        long order;
        Consumer<ByteBuffer> done;
        ByteBuffer target;
    }

    private final int width;
    private final int height;
    private final Slot[] slots = new Slot[SLOTS];
    private final ByteBuffer scratch;
    private final List<String> report = new ArrayList<>();
    private int small; // our own picture, already shrunk to the video size
    private int smallColor;
    private int gameReader; // lets us read the game's image
    private long started;
    private int source = -1;
    private boolean direct;
    private int verified;
    private long nextLook;
    private boolean closed;

    public Capture(int width, int height) {
        this.width = width;
        this.height = height;
        int renderbuffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        small = GL30.glGenFramebuffers();
        smallColor = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, smallColor);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, small);
        GL30.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_RENDERBUFFER, smallColor);
        gameReader = GL30.glGenFramebuffers();
        for (int i = 0; i < SLOTS; i++) {
            slots[i] = new Slot();
            slots[i].buffer = GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, slots[i].buffer);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, width * height * 4L, GL15.GL_STREAM_READ);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, renderbuffer);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        scratch = MemoryUtil.memAlloc(width * height * 4);
    }

    /** What was found out about this device, for the report file. */
    public List<String> report() { return report; }

    /** Hands over pictures that have arrived since the last call, oldest first. */
    public void poll() {
        if (closed) return;
        while (true) {
            Slot oldest = null;
            for (Slot s : slots) if (s.fence != 0 && (oldest == null || s.order < oldest.order)) oldest = s;
            if (oldest == null) return;
            int state = GL32.glClientWaitSync(oldest.fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0);
            if (state == GL32.GL_TIMEOUT_EXPIRED) return;
            GL32.glDeleteSync(oldest.fence);
            oldest.fence = 0;
            receive(oldest);
        }
    }

    private void receive(Slot slot) {
        int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, slot.buffer);
        ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, width * height * 4L,
                GL30.GL_MAP_READ_BIT);
        if (mapped != null) {
            flip(mapped, slot.target);
            GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        if (mapped == null || (testBroken & 2) != 0) MemoryUtil.memSet(slot.target, 0);
        // The first pictures of the fast read are compared with what the source really shows.
        if (verified < SLOTS * 2) {
            verified++;
            if (lit(slot.target) == 0) {
                ByteBuffer real = grab(source, null);
                if (lit(real) > 0) {
                    flip(real, slot.target);
                    if (!direct) report.add("background read gives black pictures, reading directly instead");
                    direct = true;
                }
            }
        }
        slot.done.accept(slot.target);
        slot.done = null;
        slot.target = null;
    }

    /**
     * Takes one picture of the screen, at the video size and top row first. done receives it,
     * now or a few frames later. Returns false when no picture could be started.
     */
    public boolean take(RenderTarget game, int windowWidth, int windowHeight, boolean minimised,
                        Supplier<ByteBuffer> target, Consumer<ByteBuffer> done) {
        if (closed) return false;
        this.game = game;
        this.windowWidth = windowWidth;
        this.windowHeight = windowHeight;
        if (source < 0 || nextLook != 0 && System.currentTimeMillis() >= nextLook) look();
        // A minimised window holds no picture; the game's own image still does.
        int from = minimised ? GAME : source;
        if (direct) {
            ByteBuffer out = target.get();
            if (out == null) return false;
            flip(grab(from, null), out);
            done.accept(out);
            return true;
        }
        Slot slot = null;
        for (Slot s : slots) if (s.done == null) { slot = s; break; }
        if (slot == null) return false;
        ByteBuffer out = target.get();
        if (out == null) return false;
        slot.done = done;
        slot.target = out;
        slot.order = started++;
        grab(from, slot);
        return true;
    }

    private RenderTarget game;
    private int windowWidth;
    private int windowHeight;

    /** Finds the source that really has the picture. */
    private void look() {
        boolean first = source < 0;
        int window = lit(grab(WINDOW, null));
        int windowError = lastError;
        int image = lit(grab(GAME, null));
        if (first) {
            report.add("window " + windowWidth + "x" + windowHeight + ": " + window + "% lit, gl error " + windowError);
            report.add("game image: " + image + "% lit, gl error " + lastError);
        }
        // The window is what the player sees, so it wins unless the other shows clearly more.
        source = window >= 2 && window * 2 >= image ? WINDOW : image > window ? GAME : WINDOW;
        // Everything dark (loading screen, night): look again shortly.
        nextLook = Math.max(window, image) < 2 ? System.currentTimeMillis() + 1000 : 0;
        if (first || nextLook == 0) report.add("recording the " + NAMES[source]);
    }

    private int lastError;

    /**
     * Copies a source into our small picture and reads it: into the slot in the background, or
     * without a slot straight into memory (bottom row first).
     */
    private ByteBuffer grab(int from, Slot slot) {
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int alignment = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int rowLength = GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
        int skipRows = GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
        int skipPixels = GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
            // Old errors are not ours.
        }
        int sourceWidth = windowWidth;
        int sourceHeight = windowHeight;
        int reader = 0;
        if (from == GAME && game.getColorTexture() instanceof GlTexture texture) {
            reader = gameReader;
            sourceWidth = game.width;
            sourceHeight = game.height;
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, reader);
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture.glId(), 0);
        }
        if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, reader);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, small);
        GL11.glClearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL30.glBlitFramebuffer(0, 0, sourceWidth, sourceHeight, 0, 0, width, height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        lastError = GL11.glGetError();
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, small);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        boolean black = from == WINDOW && (testBroken & 1) != 0;
        if (slot != null) {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, slot.buffer);
            GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            slot.fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        } else {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, scratch);
            if (black) MemoryUtil.memSet(scratch, 0);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, alignment);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, rowLength);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, skipRows);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, skipPixels);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        return scratch;
    }

    /** Percentage of the picture that is not black. */
    public static int lit(ByteBuffer pixels) {
        int count = pixels.capacity() / 4;
        int step = Math.max(1, count / 4000) | 1;
        int seen = 0;
        int bright = 0;
        for (int i = 0; i < count; i += step) {
            seen++;
            if ((pixels.getInt(i * 4) & 0x00F0F0F0) != 0) bright++;
        }
        return (bright * 100 + seen - 1) / seen;
    }

    private void flip(ByteBuffer from, ByteBuffer to) {
        long source = MemoryUtil.memAddress(from, 0);
        long target = MemoryUtil.memAddress(to, 0);
        int row = width * 4;
        for (int y = 0; y < height; y++) {
            MemoryUtil.memCopy(source + (long) (height - 1 - y) * row, target + (long) y * row, row);
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        for (Slot slot : slots) {
            if (slot.fence != 0) GL32.glDeleteSync(slot.fence);
            slot.fence = 0;
            GL15.glDeleteBuffers(slot.buffer);
        }
        GL30.glDeleteFramebuffers(small);
        GL30.glDeleteFramebuffers(gameReader);
        GL30.glDeleteRenderbuffers(smallColor);
        MemoryUtil.memFree(scratch);
    }
}
