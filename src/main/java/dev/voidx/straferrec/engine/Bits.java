package dev.voidx.straferrec.engine;

import java.util.Arrays;

/** Writes numbers bit by bit. */
final class Bits {
    byte[] data = new byte[1 << 16];
    int size;
    private long pending;
    private int count;

    void reset() {
        size = 0;
        pending = 0;
        count = 0;
    }

    /** The lowest "bits" bits of value, highest first; at most 32. */
    void put(int value, int bits) {
        pending = pending << bits | value & (1L << bits) - 1;
        count += bits;
        while (count >= 8) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            count -= 8;
            data[size++] = (byte) (pending >>> count);
        }
    }

    /** Unsigned Exp-Golomb. */
    void ue(int value) {
        int v = value + 1;
        int length = 32 - Integer.numberOfLeadingZeros(v);
        put(0, length - 1);
        put(v, length);
    }

    void se(int value) {
        ue(value > 0 ? value * 2 - 1 : -value * 2);
    }

    /** Fills the last byte with zeros. */
    void align() {
        if (count > 0) put(0, 8 - count);
    }
}
