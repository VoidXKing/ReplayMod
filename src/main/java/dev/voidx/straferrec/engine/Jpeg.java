package dev.voidx.straferrec.engine;

import org.lwjgl.stb.STBIWriteCallback;
import org.lwjgl.stb.STBImage;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** JPEG (and PNG) pictures through the game's bundled stb library. One instance per thread. */
public final class Jpeg implements AutoCloseable {
    private ByteBuffer input;
    private ByteBuffer output;
    private final STBIWriteCallback sink = STBIWriteCallback.create(
            (context, data, size) -> output.put(MemoryUtil.memByteBuffer(data, size)));

    public static final class Picture {
        public final int width;
        public final int height;
        public final int[] pixels;

        public Picture(int width, int height, int[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }
    }

    public Picture decode(byte[] data) throws IOException {
        return decode(data, null);
    }

    /** Puts the result into the old picture when the size matches, to save memory. */
    public Picture decode(byte[] data, Picture old) throws IOException {
        if (input == null || input.capacity() < data.length) {
            MemoryUtil.memFree(input);
            input = MemoryUtil.memAlloc(data.length * 3 / 2);
        }
        input.clear();
        input.put(data).flip();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(input, w, h, stack.mallocInt(1), 4);
            if (pixels == null) throw new IOException("Bad picture: " + STBImage.stbi_failure_reason());
            Picture out = old != null && old.width == w.get(0) && old.height == h.get(0) ? old
                    : new Picture(w.get(0), h.get(0), new int[w.get(0) * h.get(0)]);
            pixels.asIntBuffer().get(out.pixels);
            STBImage.stbi_image_free(pixels);
            return out;
        }
    }

    /** The result is valid until the next call. */
    public ByteBuffer encode(ByteBuffer rgba, int width, int height, int quality) {
        int room = width * height * 3 + 65536;
        if (output == null || output.capacity() < room) {
            MemoryUtil.memFree(output);
            output = MemoryUtil.memAlloc(room);
        }
        output.clear();
        STBImageWrite.stbi_write_jpg_to_func(sink, 0, width, height, 4, rgba, quality);
        output.flip();
        return output;
    }

    public static int quality(int level) {
        return level == 0 ? 55 : level == 1 ? 72 : 86;
    }

    @Override
    public void close() {
        sink.free();
        MemoryUtil.memFree(input);
        MemoryUtil.memFree(output);
        input = null;
        output = null;
    }
}
