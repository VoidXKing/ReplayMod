package dev.voidx.straferrec.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/** Sound readers for the mixer that need nothing but Java. */
public final class Sources {
    private Sources() {}

    /** The sound of one of our videos, starting at this time. */
    public static Mixer.Pcm avi(Path file, double from) {
        try {
            Avi.Reader reader = new Avi.Reader(file);
            if (!reader.hasAudio()) {
                reader.close();
                return null;
            }
            return new Mixer.Pcm() {
                private InputStream in = reader.audio(from);
                private byte[] bytes = new byte[0];

                @Override
                public int rate() {
                    return 48000;
                }

                @Override
                public int channels() {
                    return 2;
                }

                @Override
                public int read(short[] target) {
                    if (bytes.length != target.length * 2) bytes = new byte[target.length * 2];
                    try {
                        int n = in.readNBytes(bytes, 0, bytes.length);
                        ByteBuffer.wrap(bytes, 0, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(target, 0, n / 2);
                        return n / 4;
                    } catch (IOException e) {
                        return 0;
                    }
                }

                @Override
                public void restart() {
                    try {
                        in.close();
                        in = reader.audio(from);
                    } catch (IOException e) {
                        // The next read returns nothing.
                    }
                }

                @Override
                public void close() {
                    try {
                        in.close();
                        reader.close();
                    } catch (IOException ignored) {
                        // Only reading.
                    }
                }
            };
        } catch (IOException e) {
            return null;
        }
    }

    /** A 16-bit WAV file. */
    public static Mixer.Pcm wav(Path path) {
        try {
            RandomAccessFile file = new RandomAccessFile(path.toFile(), "r");
            byte[] head = new byte[24];
            int channels = 0;
            int rate = 0;
            long start = 0;
            long length = 0;
            for (long at = 12; at + 8 <= file.length(); ) {
                file.seek(at);
                file.readFully(head, 0, 8);
                String id = new String(head, 0, 4);
                long size = Integer.toUnsignedLong(ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                if (id.equals("fmt ")) {
                    file.readFully(head, 0, 16);
                    ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
                    if (b.getShort(14) == 16) channels = b.getShort(2);
                    rate = b.getInt(4);
                } else if (id.equals("data")) {
                    start = at + 8;
                    length = Math.min(size, file.length() - start);
                    break;
                }
                at += 8 + size + (size & 1);
            }
            if (channels < 1 || channels > 2 || rate <= 0 || start == 0) {
                file.close();
                return null;
            }
            int ch = channels;
            int hz = rate;
            long from = start;
            long total = length;
            return new Mixer.Pcm() {
                private long done;
                private byte[] bytes = new byte[0];

                @Override
                public int rate() {
                    return hz;
                }

                @Override
                public int channels() {
                    return ch;
                }

                @Override
                public int read(short[] target) {
                    if (bytes.length != target.length * 2) bytes = new byte[target.length * 2];
                    int want = (int) Math.min(bytes.length, total - done);
                    if (want <= 0) return 0;
                    try {
                        file.seek(from + done);
                        file.readFully(bytes, 0, want);
                    } catch (IOException e) {
                        return 0;
                    }
                    done += want;
                    ByteBuffer.wrap(bytes, 0, want).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(target, 0, want / 2);
                    return want / 2 / ch;
                }

                @Override
                public void restart() {
                    done = 0;
                }

                @Override
                public void close() {
                    try {
                        file.close();
                    } catch (IOException ignored) {
                        // Only reading.
                    }
                }
            };
        } catch (IOException e) {
            return null;
        }
    }
}
