package dev.voidx.straferrec.engine;

import java.util.Arrays;

/** A small AAC (low complexity) encoder for 48 kHz stereo, in plain Java. */
public final class Aac {
    public static final int FRAME = 1024;
    /** AudioSpecificConfig: AAC LC, 48 kHz, two channels. */
    public static final byte[] CONFIG = {0x11, (byte) 0x90};
    private static final int N = 2048;
    private static final int QUARTER = N / 4;
    private static final int BUDGET = 4096;     // bits per frame, 192 kbit/s
    private static final int TOP = 768;         // lines above 18 kHz are left out

    private static final double[] WINDOW = new double[N];
    private static final double[] COS = new double[QUARTER];
    private static final double[] SIN = new double[QUARTER];

    static {
        for (int i = 0; i < N; i++) WINDOW[i] = Math.sin(Math.PI * (i + 0.5) / N);
        for (int i = 0; i < QUARTER; i++) {
            double a = 2 * Math.PI * (i + 0.125) / N;
            COS[i] = Math.cos(a);
            SIN[i] = Math.sin(a);
        }
    }

    private final double[][] previous = new double[2][FRAME];
    private final double[] input = new double[N];
    private final double[][] spectrum = new double[2][FRAME];
    private final double[] re = new double[QUARTER];
    private final double[] im = new double[QUARTER];
    private final int[][] quantised = new int[2][FRAME];
    private final double[][] powered = new double[2][FRAME];
    private final Bits bits = new Bits();
    private final int[] bandsUsed = new int[2];
    private final int[] books = new int[64];

    /** One frame from 1024 interleaved stereo samples. */
    public byte[] encode(short[] samples) {
        for (int c = 0; c < 2; c++) {
            for (int i = 0; i < FRAME; i++) {
                input[i] = previous[c][i] * WINDOW[i];
                double now = samples[i * 2 + c];
                input[FRAME + i] = now * WINDOW[FRAME + i];
                previous[c][i] = now;
            }
            transform(input, spectrum[c]);
            for (int i = 0; i < FRAME; i++) powered[c][i] = Math.pow(Math.abs(spectrum[c][i]), 0.75);
        }
        // The finest step whose result fits the budget.
        int low = 60, high = 255;
        while (low < high) {
            int middle = (low + high) / 2;
            if (write(middle) <= BUDGET) high = middle;
            else low = middle + 1;
        }
        write(low);
        return Arrays.copyOf(bits.data, bits.size);
    }

    /** Builds the frame with this scale factor and returns its length in bits. */
    private int write(int factor) {
        double gain = Math.pow(2, -0.1875 * (factor - 100));
        for (int c = 0; c < 2; c++) {
            int[] q = quantised[c];
            int last = -1, biggest = 0;
            for (int i = 0; i < FRAME; i++) {
                int v = i < TOP ? (int) (powered[c][i] * gain + 0.4054) : 0;
                q[i] = spectrum[c][i] < 0 ? -v : v;
                if (v != 0) last = i;
                biggest = Math.max(biggest, v);
            }
            if (biggest > 8191) return Integer.MAX_VALUE;
            int bands = 0;
            while (AacTables.BANDS[bands] <= last) bands++;
            bandsUsed[c] = bands;
        }
        bits.reset();
        bits.put(1, 3);                 // a pair of channels
        bits.put(0, 4);
        bits.put(0, 1);                 // each with its own layout
        for (int c = 0; c < 2; c++) channel(c, factor);
        bits.put(7, 3);                 // end
        bits.align();
        return bits.size * 8;
    }

    private void channel(int c, int factor) {
        int bands = bandsUsed[c];
        int[] q = quantised[c];
        bits.put(factor, 8);
        bits.put(0, 1);
        bits.put(0, 2);                 // one long block
        bits.put(0, 1);                 // sine window
        bits.put(bands, 6);
        bits.put(0, 1);
        // Each band takes the code table that writes it shortest.
        for (int band = 0; band < bands; band++) {
            int from = AacTables.BANDS[band], to = AacTables.BANDS[band + 1];
            int biggest = 0;
            for (int i = from; i < to; i++) biggest = Math.max(biggest, Math.abs(q[i]));
            int book = 0;
            if (biggest > 0) {
                int first = biggest == 1 ? 1 : biggest == 2 ? 3 : biggest <= 4 ? 5 : biggest <= 7 ? 7
                        : biggest <= 12 ? 9 : 11;
                int best = Integer.MAX_VALUE;
                // The next larger family sometimes fits better too.
                for (int b = first; b <= Math.min(11, first + 3); b++) {
                    int cost = spectral(q, from, to, b, false);
                    if (cost < best) {
                        best = cost;
                        book = b;
                    }
                }
            }
            books[band] = book;
        }
        for (int band = 0; band < bands; ) {
            int end = band;
            while (end < bands && books[end] == books[band]) end++;
            bits.put(books[band], 4);
            int left = end - band;
            while (left >= 31) {
                bits.put(31, 5);
                left -= 31;
            }
            bits.put(left, 5);
            band = end;
        }
        // All bands use the same factor, so every difference is zero.
        for (int band = 0; band < bands; band++) {
            if (books[band] != 0) bits.put(AacTables.SAME_SCALE_CODE, AacTables.SAME_SCALE_BITS);
        }
        bits.put(0, 3);                 // no pulses, noise shaping or gain control
        for (int band = 0; band < bands; band++) {
            if (books[band] != 0) spectral(q, AacTables.BANDS[band], AacTables.BANDS[band + 1], books[band], true);
        }
    }

    /** Writes (or only measures) the values of one band with one of the eleven code tables. */
    private int spectral(int[] q, int from, int to, int book, boolean write) {
        int[] codes = AacTables.CODES[book - 1];
        int[] lengths = AacTables.BITS[book - 1];
        boolean signed = book == 1 || book == 2 || book == 5 || book == 6;
        int size = book <= 4 ? 4 : 2;
        int range = book <= 4 ? 3 : book <= 6 ? 9 : book <= 8 ? 8 : book <= 10 ? 13 : 17;
        int offset = book <= 2 ? 1 : signed ? 4 : 0;
        int total = 0;
        for (int i = from; i < to; i += size) {
            int index = 0;
            for (int k = 0; k < size; k++) {
                int v = signed ? q[i + k] : Math.min(Math.abs(q[i + k]), 16);
                index = index * range + v + offset;
            }
            total += lengths[index];
            if (write) bits.put(codes[index], lengths[index]);
            if (!signed) {
                for (int k = 0; k < size; k++) {
                    if (q[i + k] == 0) continue;
                    total++;
                    if (write) bits.put(q[i + k] < 0 ? 1 : 0, 1);
                }
            }
            if (book == 11) {
                for (int k = 0; k < size; k++) {
                    int v = Math.abs(q[i + k]);
                    if (v < 16) continue;
                    int n = 31 - Integer.numberOfLeadingZeros(v);
                    total += 2 * n - 3;
                    if (write) {
                        bits.put((1 << n - 4) - 1, n - 4);
                        bits.put(0, 1);
                        bits.put(v, n);
                    }
                }
            }
        }
        return total;
    }

    /** MDCT of 2048 values into 1024, through a complex FFT of 512 points. */
    private void transform(double[] x, double[] out) {
        int half = N / 2, eighth = N / 8;
        for (int i = 0; i < eighth; i++) {
            double a = -x[3 * QUARTER + 2 * i] - x[3 * QUARTER - 1 - 2 * i];
            double b = -x[QUARTER + 2 * i] + x[QUARTER - 1 - 2 * i];
            turn(i, a, b);
            a = x[2 * i] - x[half - 1 - 2 * i];
            b = -x[half + 2 * i] - x[N - 1 - 2 * i];
            turn(eighth + i, a, b);
        }
        fft();
        for (int i = 0; i < QUARTER; i++) {
            double r = re[i] * COS[i] + im[i] * SIN[i];
            double j = im[i] * COS[i] - re[i] * SIN[i];
            out[2 * i] = 2 * r;
            out[half - 1 - 2 * i] = -2 * j;
        }
    }

    private void turn(int i, double a, double b) {
        re[i] = a * COS[i] + b * SIN[i];
        im[i] = b * COS[i] - a * SIN[i];
    }

    private void fft() {
        for (int i = 1, j = 0; i < QUARTER; i++) {
            int bit = QUARTER >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int size = 2; size <= QUARTER; size <<= 1) {
            double angle = -2 * Math.PI / size;
            double stepR = Math.cos(angle), stepI = Math.sin(angle);
            for (int start = 0; start < QUARTER; start += size) {
                double wr = 1, wi = 0;
                for (int k = 0; k < size / 2; k++) {
                    int a = start + k, b = a + size / 2;
                    double r = re[b] * wr - im[b] * wi;
                    double i = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - r;
                    im[b] = im[a] - i;
                    re[a] += r;
                    im[a] += i;
                    double next = wr * stepR - wi * stepI;
                    wi = wr * stepI + wi * stepR;
                    wr = next;
                }
            }
        }
    }
}
