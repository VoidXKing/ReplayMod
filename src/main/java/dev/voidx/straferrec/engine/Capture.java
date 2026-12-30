package dev.voidx.straferrec.engine;

import com.mojang.blaze3d.buffers.GpuBuffer;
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
     * Starts a copy of the screen. A moment later target() supplies memory, the picture is put
     * there top row first and done receives it. Does nothing when the card is still busy.
     */
    public boolean take(RenderTarget screen, Supplier<ByteBuffer> target, Consumer<ByteBuffer> done) {
        int slot = 0;
        while (slot < SLOTS && busy[slot]) slot++;
        if (closed || slot == SLOTS || screen.getColorTextureView() == null) return false;
        int used = slot;
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try (RenderPass pass = encoder.createRenderPass(() -> "strafer_rec shrink", view, OptionalInt.empty())) {
            pass.setPipeline(RenderPipelines.TRACY_BLIT);
            pass.bindTexture("InSampler", screen.getColorTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.draw(0, 3);
        }
        busy[used] = true;
        encoder.copyTextureToBuffer(texture, buffers[used], 0, () -> {
            ByteBuffer out = closed ? null : target.get();
            if (out != null) {
                try (GpuBuffer.MappedView mapped = RenderSystem.getDevice().createCommandEncoder()
                        .mapBuffer(buffers[used], true, false)) {
                    long from = MemoryUtil.memAddress(mapped.data());
                    long to = MemoryUtil.memAddress(out, 0);
                    int row = width * 4;
                    for (int y = 0; y < height; y++) {
                        MemoryUtil.memCopy(from + (long) (height - 1 - y) * row, to + (long) y * row, row);
                    }
                }
                done.accept(out);
            }
            busy[used] = false;
            if (closed) release();
        }, 0);
        return true;
    }

    public void close() {
        if (closed) return;
        closed = true;
        release();
    }

    private void release() {
        for (boolean b : busy) if (b) return;
        for (GpuBuffer buffer : buffers) buffer.close();
        view.close();
        texture.close();
    }
}
