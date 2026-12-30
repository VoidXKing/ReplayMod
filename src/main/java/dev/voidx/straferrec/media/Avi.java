package dev.voidx.straferrec.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Motion-JPEG AVI with 48 kHz stereo sound. Used when FFmpeg is not available (phones),
 * and readable by normal video players. Plain Java.
 */
public final class Avi {
    private static final int RATE = 48000;

    private Avi() {}

    private static final class Ints {
        int[] data = new int[1024];
        int size;

        void add(int value) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            data[size++] = value;
        }
    }

    public static final class Writer implements AutoCloseable {
        private final RandomAccessFile file;
        private final FileChannel out;
        private final int width;
        private final int height;
        private final int fps;
        private final Ints ids = new Ints();
        private final Ints offsets = new Ints();
        private final Ints sizes = new Ints();
        private int frames;
        private int samples;
        private int biggest;

        public Writer(Path path, int width, int height, int fps) throws IOException {
            this.width = width;
            this.height = height;
            this.fps = fps;
            file = new RandomAccessFile(path.toFile(), "rw");
            file.setLength(0);
            out = file.getChannel();
            write(header());
        }

        private ByteBuffer header() {
            ByteBuffer b = ByteBuffer.allocate(326).order(ByteOrder.LITTLE_ENDIAN);
            tag(b, "RIFF").putInt(0);
            tag(b, "AVI ");
            tag(b, "LIST").putInt(294);
            tag(b, "hdrl");
            tag(b, "avih").putInt(56);
            b.putInt(1_000_000 / fps).putInt(0).putInt(0).putInt(0x10).putInt(frames).putInt(0).putInt(2)
                    .putInt(biggest).putInt(width).putInt(height).putInt(0).putInt(0).putInt(0).putInt(0);
            tag(b, "LIST").putInt(116);
            tag(b, "strl");
            tag(b, "strh").putInt(56);
            tag(b, "vids");
            tag(b, "MJPG").putInt(0).putInt(0).putInt(0).putInt(1).putInt(fps).putInt(0).putInt(frames)
                    .putInt(biggest).putInt(-1).putInt(0).putShort((short) 0).putShort((short) 0)
                    .putShort((short) width).putShort((short) height);
            tag(b, "strf").putInt(40);
            b.putInt(40).putInt(width).putInt(height).putShort((short) 1).putShort((short) 24);
            tag(b, "MJPG").putInt(width * height * 3).putInt(0).putInt(0).putInt(0).putInt(0);
            tag(b, "LIST").putInt(94);
            tag(b, "strl");
            tag(b, "strh").putInt(56);
            tag(b, "auds").putInt(0).putInt(0).putInt(0).putInt(0).putInt(1).putInt(RATE).putInt(0).putInt(samples)
                    .putInt(RATE * 4).putInt(-1).putInt(4).putInt(0).putInt(0);
            tag(b, "strf").putInt(18);
            b.putShort((short) 1).putShort((short) 2).putInt(RATE).putInt(RATE * 4).putShort((short) 4)
                    .putShort((short) 16).putShort((short) 0);
            tag(b, "LIST").putInt(0);
            tag(b, "movi");
            b.flip();
            return b;
        }

        private static ByteBuffer tag(ByteBuffer b, String name) {
            for (int i = 0; i < 4; i++) b.put((byte) name.charAt(i));
            return b;
        }

        private void write(ByteBuffer data) throws IOException {
            while (data.hasRemaining()) out.write(data);
        }

        private void chunk(String id, ByteBuffer data) throws IOException {
            int length = data.remaining();
            ids.add(id.charAt(1));
            offsets.add((int) out.position());
            sizes.add(length);
            ByteBuffer head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            tag(head, id).putInt(length).flip();
            write(head);
            write(data);
            if (length % 2 != 0) write(ByteBuffer.allocate(1));
            biggest = Math.max(biggest, length);
        }

        public void frame(ByteBuffer jpeg) throws IOException {
            chunk("00dc", jpeg);
            frames++;
        }

        /** Shows the previous picture again without storing it twice. */
        public void repeat() throws IOException {
            frame(ByteBuffer.allocate(0));
        }

        /** 16-bit stereo samples, little endian. */
        public void audio(InputStream pcm) throws IOException {
            byte[] block = new byte[RATE * 4 / 2];
            for (int n; (n = pcm.readNBytes(block, 0, block.length)) > 0; ) {
                chunk("01wb", ByteBuffer.wrap(block, 0, n));
                samples += n / 4;
            }
        }

        public long bytes() throws IOException {
            return out.position();
        }

        public int frames() {
            return frames;
        }

        @Override
        public void close() throws IOException {
            try (file) {
                int moviEnd = (int) out.position();
                ByteBuffer index = ByteBuffer.allocate(8 + ids.size * 16).order(ByteOrder.LITTLE_ENDIAN);
                tag(index, "idx1").putInt(ids.size * 16);
                for (int i = 0; i < ids.size; i++) {
                    tag(index, ids.data[i] == '0' ? "00dc" : "01wb").putInt(0x10)
                            .putInt(offsets.data[i] - 322).putInt(sizes.data[i]);
                }
                index.flip();
                write(index);
                int end = (int) out.position();
                out.position(0);
                ByteBuffer head = header();
                head.putInt(4, end - 8);
                head.putInt(318, moviEnd - 322);
                write(head);
            }
        }
    }

    /** Reads Motion-JPEG AVI files: ours, and ones converted by FFmpeg. */
    public static final class Reader implements AutoCloseable {
        private final RandomAccessFile file;
        private final Ints frameAt = new Ints();
        private final Ints frameSize = new Ints();
        private final Ints audioAt = new Ints();
        private final Ints audioSize = new Ints();
        private final Path path;
        private boolean soundUsable;
        private String stream = "";
        public int width;
        public int height;
        public double fps = 30;

        public Reader(Path path) throws IOException {
            this.path = path;
            file = new RandomAccessFile(path.toFile(), "r");
            try {
                byte[] head = new byte[12];
                file.readFully(head);
                if (!new String(head, 0, 4).equals("RIFF") || !new String(head, 8, 4).equals("AVI ")) {
                    throw new IOException("Not an AVI file: " + path.getFileName());
                }
                walk(12, file.length());
                if (frameAt.size == 0 || width <= 0 || height <= 0) throw new IOException("No pictures in " + path.getFileName());
            } catch (IOException e) {
                file.close();
                throw e;
            }
        }

        private void walk(long at, long end) throws IOException {
            byte[] head = new byte[12];
            while (at + 8 <= end) {
                file.seek(at);
                file.readFully(head, 0, 8);
                String id = new String(head, 0, 4);
                long length = Integer.toUnsignedLong(ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                long data = at + 8;
                if (id.equals("LIST")) {
                    walk(data + 4, Math.min(end, data + length));
                } else if (id.endsWith("dc") && Character.isDigit(id.charAt(0))) {
                    frameAt.add((int) data);
                    frameSize.add((int) length);
                } else if (id.endsWith("wb") && Character.isDigit(id.charAt(0))) {
                    audioAt.add((int) data);
                    audioSize.add((int) length);
                } else if (id.equals("avih") || id.equals("strh") || id.equals("strf")) {
                    byte[] body = new byte[(int) Math.min(length, 64)];
                    file.seek(data);
                    file.readFully(body);
                    ByteBuffer b = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
                    if (id.equals("avih") && body.length >= 40) {
                        width = b.getInt(32);
                        height = b.getInt(36);
                    } else if (id.equals("strh") && body.length >= 28) {
                        stream = new String(body, 0, 4);
                        if (stream.equals("vids") && b.getInt(20) > 0) fps = b.getInt(24) / (double) b.getInt(20);
                    } else if (id.equals("strf") && stream.equals("auds") && body.length >= 16) {
                        soundUsable = b.getShort(0) == 1 && b.getShort(2) == 2 && b.getInt(4) == RATE && b.getShort(14) == 16;
                    }
                }
                at = data + length + (length & 1);
            }
        }

        public int frames() {
            return frameAt.size;
        }

        public boolean hasAudio() {
            return soundUsable && audioAt.size > 0;
        }

        /** Index of the stored picture shown at this frame number. */
        public int picture(int frame) {
            int i = Math.max(0, Math.min(frameAt.size - 1, frame));
            while (i > 0 && frameSize.data[i] == 0) i--;
            return i;
        }

        public byte[] jpeg(int picture) throws IOException {
            byte[] data = new byte[frameSize.data[picture]];
            file.seek(Integer.toUnsignedLong(frameAt.data[picture]));
            file.readFully(data);
            return data;
        }

        /** The sound from this time on, as raw samples. */
        public InputStream audio(double from) throws IOException {
            RandomAccessFile in = new RandomAccessFile(path.toFile(), "r");
            long skip = (long) (from * RATE) * 4;
            return new InputStream() {
                private int chunk;
                private int done;
                {
                    while (chunk < audioSize.size && skip - done >= audioSize.data[chunk]) done += audioSize.data[chunk++];
                    done = (int) Math.max(0, Math.min(skip - done, chunk < audioSize.size ? audioSize.data[chunk] : 0));
                }

                @Override
                public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
                }

                @Override
                public int read(byte[] target, int offset, int length) throws IOException {
                    while (chunk < audioSize.size && done >= audioSize.data[chunk]) {
                        chunk++;
                        done = 0;
                    }
                    if (chunk >= audioSize.size) return -1;
                    in.seek(Integer.toUnsignedLong(audioAt.data[chunk]) + done);
                    int n = in.read(target, offset, Math.min(length, audioSize.data[chunk] - done));
                    if (n > 0) done += n;
                    return n;
                }

                @Override
                public void close() throws IOException {
                    in.close();
                }
            };
        }

        @Override
        public void close() throws IOException {
            file.close();
        }
    }
}
