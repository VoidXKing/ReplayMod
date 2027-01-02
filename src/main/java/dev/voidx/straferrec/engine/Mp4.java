package dev.voidx.straferrec.engine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Writes H.264 and AAC into an MP4 file. Picture times are kept exactly as given. */
public final class Mp4 implements AutoCloseable {
    public static final int CLOCK = 90000;
    private static final int RATE = 48000;

    private static final class Sample {
        long offset;
        int size;
        long duration;
        boolean key;
    }

    private final RandomAccessFile file;
    private final int width;
    private final int height;
    private final byte[] sps;
    private final byte[] pps;
    private final List<Sample> video = new ArrayList<>();
    private final List<Sample> audio = new ArrayList<>();

    public Mp4(Path path, int width, int height, byte[] sps, byte[] pps) throws IOException {
        this.width = width;
        this.height = height;
        this.sps = sps;
        this.pps = pps;
        file = new RandomAccessFile(path.toFile(), "rw");
        file.setLength(0);
        file.write(box("ftyp", b -> {
            text(b, "isom");
            int32(b, 0x200);
            text(b, "isomiso2avc1mp41");
        }));
        file.writeInt(1);           // the data box has a 64 bit length
        file.writeBytes("mdat");
        file.writeLong(0);
        file.seek(file.length());
    }

    public long bytes() throws IOException {
        return file.length();
    }

    /** One picture: a NAL unit without start code, shown for this many clock ticks. */
    public void video(byte[] nal, long duration, boolean key) throws IOException {
        Sample s = new Sample();
        s.offset = file.getFilePointer();
        s.size = nal.length + 4;
        s.duration = duration;
        s.key = key;
        file.writeInt(nal.length);
        file.write(nal);
        video.add(s);
    }

    public void audio(byte[] frame) throws IOException {
        Sample s = new Sample();
        s.offset = file.getFilePointer();
        s.size = frame.length;
        s.duration = Aac.FRAME;
        file.write(frame);
        audio.add(s);
    }

    @Override
    public void close() throws IOException {
        try (file) {
            long end = file.getFilePointer();
            file.write(moov());
            // The data box starts right after the file type box, whose length comes first.
            file.seek(0);
            long start = file.readInt();
            file.seek(start + 8);
            file.writeLong(end - start);
        }
    }

    private static void int32(ByteArrayOutputStream b, long v) {
        b.write((int) (v >>> 24));
        b.write((int) (v >>> 16));
        b.write((int) (v >>> 8));
        b.write((int) v);
    }

    private static void int16(ByteArrayOutputStream b, int v) {
        b.write(v >>> 8);
        b.write(v);
    }

    private static void int64(ByteArrayOutputStream b, long v) {
        int32(b, v >>> 32);
        int32(b, v);
    }

    private static void text(ByteArrayOutputStream b, String s) {
        for (int i = 0; i < s.length(); i++) b.write(s.charAt(i));
    }

    private static void zeros(ByteArrayOutputStream b, int n) {
        for (int i = 0; i < n; i++) b.write(0);
    }

    private static byte[] box(String type, Consumer<ByteArrayOutputStream> body) {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        body.accept(content);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int32(b, content.size() + 8);
        text(b, type);
        b.writeBytes(content.toByteArray());
        return b.toByteArray();
    }

    private static byte[] full(String type, int flags, Consumer<ByteArrayOutputStream> body) {
        return box(type, b -> {
            int32(b, flags);
            body.accept(b);
        });
    }

    private static long length(List<Sample> samples) {
        long total = 0;
        for (Sample s : samples) total += s.duration;
        return total;
    }

    private byte[] moov() {
        long videoMillis = length(video) * 1000 / CLOCK;
        long audioMillis = length(audio) * 1000 / RATE;
        return box("moov", moov -> {
            moov.writeBytes(full("mvhd", 0, b -> {
                int32(b, 0);
                int32(b, 0);
                int32(b, 1000);
                int32(b, Math.max(videoMillis, audioMillis));
                int32(b, 0x10000);
                int16(b, 0x100);
                zeros(b, 10);
                matrix(b);
                zeros(b, 24);
                int32(b, 3);
            }));
            moov.writeBytes(track(1, videoMillis, true));
            if (!audio.isEmpty()) moov.writeBytes(track(2, audioMillis, false));
        });
    }

    private static void matrix(ByteArrayOutputStream b) {
        int[] m = {0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000};
        for (int v : m) int32(b, v);
    }

    private byte[] track(int id, long millis, boolean picture) {
        List<Sample> samples = picture ? video : audio;
        return box("trak", trak -> {
            trak.writeBytes(full("tkhd", 7, b -> {
                int32(b, 0);
                int32(b, 0);
                int32(b, id);
                int32(b, 0);
                int32(b, millis);
                zeros(b, 8);
                int16(b, 0);
                int16(b, 0);
                int16(b, picture ? 0 : 0x100);
                int16(b, 0);
                matrix(b);
                int32(b, picture ? (long) width << 16 : 0);
                int32(b, picture ? (long) height << 16 : 0);
            }));
            if (!picture) {
                // The sound encoder starts one frame early; players skip that.
                trak.writeBytes(box("edts", edts -> edts.writeBytes(full("elst", 0, b -> {
                    int32(b, 1);
                    int32(b, Math.max(0, millis - Aac.FRAME * 1000 / RATE));
                    int32(b, Aac.FRAME);
                    int32(b, 0x10000);
                }))));
            }
            trak.writeBytes(box("mdia", mdia -> {
                mdia.writeBytes(full("mdhd", 0, b -> {
                    int32(b, 0);
                    int32(b, 0);
                    int32(b, picture ? CLOCK : RATE);
                    int32(b, length(samples));
                    int16(b, 0x55C4);
                    int16(b, 0);
                }));
                mdia.writeBytes(full("hdlr", 0, b -> {
                    int32(b, 0);
                    text(b, picture ? "vide" : "soun");
                    zeros(b, 12);
                    text(b, picture ? "Video" : "Sound");
                    b.write(0);
                }));
                mdia.writeBytes(box("minf", minf -> {
                    minf.writeBytes(picture ? full("vmhd", 1, b -> zeros(b, 8)) : full("smhd", 0, b -> zeros(b, 4)));
                    minf.writeBytes(box("dinf", dinf -> dinf.writeBytes(full("dref", 0, b -> {
                        int32(b, 1);
                        b.writeBytes(full("url ", 1, u -> { }));
                    }))));
                    minf.writeBytes(table(samples, picture));
                }));
            }));
        });
    }

    private byte[] table(List<Sample> samples, boolean picture) {
        return box("stbl", stbl -> {
            stbl.writeBytes(full("stsd", 0, b -> {
                int32(b, 1);
                b.writeBytes(picture ? avc1() : mp4a());
            }));
            stbl.writeBytes(full("stts", 0, b -> {
                ByteArrayOutputStream runs = new ByteArrayOutputStream();
                int count = 0;
                for (int i = 0; i < samples.size(); ) {
                    int j = i;
                    while (j < samples.size() && samples.get(j).duration == samples.get(i).duration) j++;
                    int32(runs, j - i);
                    int32(runs, samples.get(i).duration);
                    count++;
                    i = j;
                }
                int32(b, count);
                b.writeBytes(runs.toByteArray());
            }));
            if (picture) {
                stbl.writeBytes(full("stss", 0, b -> {
                    int keys = 0;
                    for (Sample s : samples) if (s.key) keys++;
                    int32(b, keys);
                    for (int i = 0; i < samples.size(); i++) if (samples.get(i).key) int32(b, i + 1);
                }));
            }
            stbl.writeBytes(full("stsc", 0, b -> {
                int32(b, 1);
                int32(b, 1);
                int32(b, 1);
                int32(b, 1);
            }));
            stbl.writeBytes(full("stsz", 0, b -> {
                int32(b, 0);
                int32(b, samples.size());
                for (Sample s : samples) int32(b, s.size);
            }));
            stbl.writeBytes(full("co64", 0, b -> {
                int32(b, samples.size());
                for (Sample s : samples) int64(b, s.offset);
            }));
        });
    }

    private byte[] avc1() {
        return box("avc1", b -> {
            zeros(b, 6);
            int16(b, 1);
            zeros(b, 16);
            int16(b, width);
            int16(b, height);
            int32(b, 0x480000);
            int32(b, 0x480000);
            int32(b, 0);
            int16(b, 1);
            zeros(b, 32);
            int16(b, 24);
            int16(b, -1);
            b.writeBytes(box("avcC", c -> {
                c.write(1);
                c.write(sps[1]);
                c.write(sps[2]);
                c.write(sps[3]);
                c.write(0xFF);
                c.write(0xE1);
                int16(c, sps.length);
                c.writeBytes(sps);
                c.write(1);
                int16(c, pps.length);
                c.writeBytes(pps);
            }));
        });
    }

    private static byte[] mp4a() {
        return box("mp4a", b -> {
            zeros(b, 6);
            int16(b, 1);
            zeros(b, 8);
            int16(b, 2);
            int16(b, 16);
            int32(b, 0);
            int32(b, (long) RATE << 16);
            b.writeBytes(full("esds", 0, e -> {
                e.writeBytes(ByteBuffer.wrap(new byte[]{
                        0x03, 25, 0, 2, 0,
                        0x04, 17, 0x40, 0x15, 0, 0, 0, 0, 2, (byte) 0xEE, 0, 0, 2, (byte) 0xEE, 0,
                        0x05, 2, Aac.CONFIG[0], Aac.CONFIG[1],
                        0x06, 1, 2}).array());
            }));
        });
    }
}
