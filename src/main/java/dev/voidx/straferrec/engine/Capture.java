package dev.voidx.straferrec.engine;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.renderer.RenderPipelines;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Copies the screen without stalling the game: the graphics card shrinks the picture to the
 * video size first, then hands it over when it is ready. Render thread only.
 */
public final class Capture {
    private static final int SLOTS = 3;

    private final int width;
    private final int height;
    private final GpuTexture texture;
    private final GpuTextureView view;
    private final GpuBuffer[] buffers = new GpuBuffer[SLOTS];
    private final boolean[] busy = new boolean[SLOTS];
    private boolean closed;
    private int framebuffer;
    /** For the in-game test: makes pictures of the game's image come out black. */
    public static boolean testBlank;

    public Capture(int width, int height) {
        this.width = width;
        this.height = height;
        GpuDevice device = RenderSystem.getDevice();
        texture = device.createTexture("strafer_rec capture",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC, TextureFormat.RGBA8, width, height, 1, 1);
        view = device.createTextureView(texture);
        for (int i = 0; i < SLOTS; i++) {
            buffers[i] = device.createBuffer(() -> "strafer_rec pixels",
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, width * height * 4L);
        }
    }

    /**
     * Starts a copy of the game's image. A moment later target() supplies memory, the picture is
     * put there top row first and done receives it. Does nothing when the card is still busy.
     */
    public boolean take(RenderTarget screen, Supplier<ByteBuffer> target, Consumer<ByteBuffer> done) {
        int slot = freeSlot();
        if (slot < 0 || screen.getColorTextureView() == null) return false;
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        if (testBlank) {
            encoder.clearColorTexture(texture, 0xFF000000);
        } else {
            try (RenderPass pass = encoder.createRenderPass(() -> "strafer_rec shrink", view, OptionalInt.empty())) {
                pass.setPipeline(RenderPipelines.TRACY_BLIT);
                pass.bindTexture("InSampler", screen.getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.draw(0, 3);
            }
        }
        read(encoder, slot, target, done);
        return true;
    }

    /**
     * Like take, but copies what the window is about to show. Used when the game's own image is
     * black, which happens when something else draws straight to the window.
     */
    public boolean takeWindow(int windowWidth, int windowHeight, Supplier<ByteBuffer> target,
                              Consumer<ByteBuffer> done) {
        int slot = freeSlot();
        if (slot < 0 || windowWidth <= 0 || windowHeight <= 0 || !(texture instanceof GlTexture gl)) return false;
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (framebuffer == 0) {
            framebuffer = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, gl.glId(), 0);
        }
        if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GL30.glBlitFramebuffer(0, 0, windowWidth, windowHeight, 0, 0, width, height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        read(RenderSystem.getDevice().createCommandEncoder(), slot, target, done);
        return true;
    }

    private int freeSlot() {
        if (closed) return -1;
        for (int i = 0; i < SLOTS; i++) if (!busy[i]) return i;
        return -1;
    }

    private void read(CommandEncoder encoder, int slot, Supplier<ByteBuffer> target, Consumer<ByteBuffer> done) {
        busy[slot] = true;
        encoder.copyTextureToBuffer(texture, buffers[slot], 0, () -> {
            ByteBuffer out = closed ? null : target.get();
            if (out != null) {
                try (GpuBuffer.MappedView mapped = RenderSystem.getDevice().createCommandEncoder()
                        .mapBuffer(buffers[slot], true, false)) {
                    long from = MemoryUtil.memAddress(mapped.data());
                    long to = MemoryUtil.memAddress(out, 0);
                    int row = width * 4;
                    for (int y = 0; y < height; y++) {
                        MemoryUtil.memCopy(from + (long) (height - 1 - y) * row, to + (long) y * row, row);
                    }
                }
                done.accept(out);
            }
            busy[slot] = false;
            if (closed) release();
        }, 0);
    }

    public void close() {
        if (closed) return;
        closed = true;
        release();
    }

    private void release() {
        for (boolean b : busy) if (b) return;
        for (GpuBuffer buffer : buffers) buffer.close();
        if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
        framebuffer = 0;
        view.close();
        texture.close();
    }
}
