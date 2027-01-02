package dev.voidx.straferrec.engine;

import java.util.Arrays;

/**
 * A small H.264 (constrained baseline) encoder in plain Java, so that phones can make MP4 files
 * without any other program. Key pictures use whole-block prediction; other pictures copy moved
 * blocks from the picture before. One instance per thread.
 */
public final class H264 {
    private static final int[] ZIGZAG = {0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15};
    private static final int[][] MF = {{13107, 5243, 8066}, {11916, 4660, 7490}, {10082, 4194, 6554},
            {9362, 3647, 5825}, {8192, 3355, 5243}, {7282, 2893, 4559}};
    private static final int[][] V = {{10, 16, 13}, {11, 18, 14}, {13, 20, 16}, {14, 23, 18}, {16, 25, 20},
            {18, 29, 23}};
    /** 0, 1 or 2 for each of the 16 places of a block: how it is scaled. */
    private static final int[] KIND = {0, 2, 0, 2, 2, 1, 2, 1, 0, 2, 0, 2, 2, 1, 2, 1};

    private final int width;
    private final int height;
    private final int mbw;
    private final int mbh;
    private final int stride;
    private final int chromaStride;
    private final int level;
    private final int qp;
    private final int chromaQp;

    private final byte[] sourceY;
    private final byte[][] sourceC;
    private byte[] recY;
    private byte[][] recC;
    private byte[] refY;
    private byte[][] refC;

    private final byte[] countY;      // non-zero values per 4x4 block, for the code tables
    private final byte[][] countC;
    private final int[] mvx;          // per macroblock, whole pixels
    private final int[] mvy;
    private final boolean[] inter;
    private final int[] lastX;
    private final int[] lastY;

    private final Bits bits = new Bits();
    private byte[] nal = new byte[1 << 16];

    private final int[][] levels = new int[16][16];
    private final int[] dc = new int[16];
    private final int[] dcLevels = new int[16];
    private final int[][][] chromaLevels = new int[2][4][16];
    private final int[][] chromaDc = new int[2][4];
    private final int[] block = new int[16];
    private final int[] scan = new int[16];
    private final int[] run = new int[16];
    private final int[] value = new int[16];
    private final int[] predY = new int[256];
    private final int[][] predC = new int[2][64];

    private int frameNumber;
    private int keyCount;

    public H264(int width, int height, int fps, int qp) {
        this.width = width;
        this.height = height;
        this.qp = qp;
        this.chromaQp = qp < 30 ? qp : new int[]{29, 30, 31, 32, 32, 33, 34, 34, 35, 35}[Math.min(9, qp - 30)];
        mbw = (width + 15) / 16;
        mbh = (height + 15) / 16;
        stride = mbw * 16;
        chromaStride = mbw * 8;
        long perSecond = (long) mbw * mbh * Math.max(1, fps);
        level = perSecond <= 108000 && mbw * mbh <= 3600 ? 31 : perSecond <= 245760 ? 41
                : perSecond <= 522240 ? 42 : perSecond <= 983040 ? 51 : 52;
        int size = stride * mbh * 16;
        sourceY = new byte[size];
        sourceC = new byte[2][size / 4];
        recY = new byte[size];
        recC = new byte[2][size / 4];
        refY = new byte[size];
        refC = new byte[2][size / 4];
        countY = new byte[mbw * 4 * mbh * 4];
        countC = new byte[2][mbw * 2 * mbh * 2];
        mvx = new int[mbw * mbh];
        mvy = new int[mbw * mbh];
        inter = new boolean[mbw * mbh];
        lastX = new int[mbw * mbh];
        lastY = new int[mbw * mbh];
    }

    // ---- headers ---------------------------------------------------------------------------

    /** The sequence parameter set, including its first (type) byte. */
    public byte[] sps() {
        bits.reset();
        bits.put(66, 8);        // baseline
        bits.put(0xC0, 8);      // constrained
        bits.put(level, 8);
        bits.ue(0);             // id
        bits.ue(0);             // frame number uses 4 bits
        bits.ue(2);             // pictures are shown in the order they come
        bits.ue(1);             // one reference picture
        bits.put(0, 1);
        bits.ue(mbw - 1);
        bits.ue(mbh - 1);
        bits.put(1, 1);         // progressive
        bits.put(1, 1);
        int right = (mbw * 16 - width) / 2;
        int bottom = (mbh * 16 - height) / 2;
        bits.put(right + bottom > 0 ? 1 : 0, 1);
        if (right + bottom > 0) {
            bits.ue(0);
            bits.ue(right);
            bits.ue(0);
            bits.ue(bottom);
        }
        bits.put(1, 1);         // extra information: the colours
        bits.put(0, 1);
        bits.put(0, 1);
        bits.put(1, 1);         // video signal type
        bits.put(5, 3);
        bits.put(0, 1);         // limited range
        bits.put(1, 1);
        bits.put(6, 8);         // primaries, transfer and matrix of BT.601
        bits.put(6, 8);
        bits.put(6, 8);
        bits.put(0, 5);         // chroma place, timing, two hrd, picture structure
        bits.put(0, 1);         // no restriction block
        return finish(0x67);
    }

    public byte[] pps() {
        bits.reset();
        bits.ue(0);
        bits.ue(0);
        bits.put(0, 2);         // CAVLC, no field order
        bits.ue(0);
        bits.ue(0);
        bits.ue(0);
        bits.put(0, 3);
        bits.se(qp - 26);
        bits.se(0);
        bits.se(0);
        bits.put(1, 1);         // the slice says how edges are filtered
        bits.put(0, 2);
        return finish(0x68);
    }

    /** Closes the bit string and protects byte patterns that mean something else. */
    private byte[] finish(int type) {
        bits.put(1, 1);
        bits.align();
        int need = bits.size * 3 / 2 + 8;
        if (nal.length < need) nal = new byte[need];
        int n = 0;
        nal[n++] = (byte) type;
        int zeros = 0;
        for (int i = 0; i < bits.size; i++) {
            int b = bits.data[i] & 255;
            if (zeros >= 2 && b <= 3) {
                nal[n++] = 3;
                zeros = 0;
            }
            nal[n++] = (byte) b;
            zeros = b == 0 ? zeros + 1 : 0;
        }
        return Arrays.copyOf(nal, n);
    }

    // ---- pictures --------------------------------------------------------------------------

    /**
     * Encodes one picture given as 0xAABBGGRR values, top row first. A key picture stands on its
     * own. Returns one NAL unit without start code.
     */
    public byte[] encode(int[] pixels, boolean key) {
        convert(pixels);
        bits.reset();
        bits.ue(0);                       // first block
        bits.ue(key ? 7 : 5);             // slice type
        bits.ue(0);                       // parameter set
        if (key) {
            frameNumber = 0;
            bits.put(0, 4);
            bits.ue(keyCount++ & 1);
            bits.put(0, 2);
        } else {
            frameNumber = (frameNumber + 1) & 15;
            bits.put(frameNumber, 4);
            bits.put(0, 1);               // reference count as set before
            bits.put(0, 1);               // no reordering
            bits.put(0, 1);               // normal reference marking
        }
        bits.se(0);                       // quality as set before
        bits.ue(1);                       // no edge filter

        int skipped = 0;
        for (int my = 0; my < mbh; my++) {
            for (int mx = 0; mx < mbw; mx++) {
                if (key) {
                    bits.ue(intraType(mx, my));
                    intra(mx, my);
                } else if (predicted(mx, my, skipped)) {
                    skipped++;
                } else {
                    skipped = 0;
                }
            }
        }
        if (!key && skipped > 0) bits.ue(skipped);

        System.arraycopy(mvx, 0, lastX, 0, mvx.length);
        System.arraycopy(mvy, 0, lastY, 0, mvy.length);
        byte[] unit = finish(key ? 0x65 : 0x41);
        byte[] swap = refY;
        refY = recY;
        recY = swap;
        byte[][] swapC = refC;
        refC = recC;
        recC = swapC;
        return unit;
    }

    private void convert(int[] pixels) {
        for (int y = 0; y < mbh * 16; y += 2) {
            for (int x = 0; x < stride; x += 2) {
                int r = 0, g = 0, b = 0;
                for (int k = 0; k < 4; k++) {
                    int px = Math.min(width - 1, x + (k & 1));
                    int py = Math.min(height - 1, y + (k >> 1));
                    int p = pixels[py * width + px];
                    int pr = p & 255, pg = p >> 8 & 255, pb = p >> 16 & 255;
                    sourceY[(y + (k >> 1)) * stride + x + (k & 1)] =
                            (byte) (((66 * pr + 129 * pg + 25 * pb + 128) >> 8) + 16);
                    r += pr;
                    g += pg;
                    b += pb;
                }
                r = r + 2 >> 2;
                g = g + 2 >> 2;
                b = b + 2 >> 2;
                int at = (y >> 1) * chromaStride + (x >> 1);
                sourceC[0][at] = (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                sourceC[1][at] = (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
            }
        }
    }

    // ---- intra -----------------------------------------------------------------------------

    private int lumaMode;
    private int chromaMode;
    private boolean lumaAc;
    private int chromaPattern;

    /** Chooses the prediction and does the transforms; returns the macroblock type number. */
    private int intraType(int mx, int my) {
        prepareIntra(mx, my);
        return 1 + lumaMode + 4 * chromaPattern + (lumaAc ? 12 : 0);
    }

    private void prepareIntra(int mx, int my) {
        int best = Integer.MAX_VALUE;
        for (int mode = 0; mode < 3; mode++) {
            if (mode == 0 && my == 0 || mode == 1 && mx == 0) continue;
            predictLuma(mx, my, mode);
            int cost = difference(mx, my);
            if (cost < best) {
                best = cost;
                lumaMode = mode;
            }
        }
        predictLuma(mx, my, lumaMode);

        lumaAc = false;
        for (int b = 0; b < 16; b++) {
            int bx = (b & 1) + (b >> 2 & 1) * 2;
            int by = (b >> 1 & 1) + (b >> 3 & 1) * 2;
            forward(sourceY, stride, mx * 16 + bx * 4, my * 16 + by * 4, predY, 16, bx * 4, by * 4);
            dc[by * 4 + bx] = block[0];
            lumaAc |= quantise(levels[b], qp, 1, 3);
        }
        // The sixteen averages get their own transform.
        hadamard(dc);
        int shift = 16 + qp / 6;
        int round = (2 << (15 + qp / 6)) / 3;
        int scale = MF[qp % 6][0];
        for (int i = 0; i < 16; i++) {
            int v = dc[i] / 2;
            int level = (int) ((Math.abs((long) v) * scale + round) >> shift);
            level = Math.min(level, 2000);
            dcLevels[i] = v < 0 ? -level : level;
        }

        chromaMode = 0; // DC
        for (int c = 0; c < 2; c++) predictChroma(mx, my, c);
        chroma(mx, my, 3);

        // Rebuild the picture exactly as the player will.
        int[] back = dc;
        System.arraycopy(dcLevels, 0, back, 0, 16);
        hadamard(back);
        int ls = V[qp % 6][0] * 16;
        for (int i = 0; i < 16; i++) {
            back[i] = qp >= 36 ? back[i] * ls << qp / 6 - 6 : back[i] * ls + (1 << 5 - qp / 6) >> 6 - qp / 6;
        }
        for (int b = 0; b < 16; b++) {
            int bx = (b & 1) + (b >> 2 & 1) * 2;
            int by = (b >> 1 & 1) + (b >> 3 & 1) * 2;
            dequantise(levels[b], qp, 1);
            block[0] = back[by * 4 + bx];
            rebuild(recY, stride, mx * 16 + bx * 4, my * 16 + by * 4, predY, 16, bx * 4, by * 4);
        }
    }

    private void intra(int mx, int my) {
        int mb = my * mbw + mx;
        inter[mb] = false;
        mvx[mb] = mvy[mb] = 0;
        bits.ue(chromaMode);
        bits.se(0);
        // Sixteen averages, in zig-zag order, counted like the first block.
        for (int i = 0; i < 16; i++) scan[i] = dcLevels[ZIGZAG[i]];
        residual(16, contextY(mx * 4, my * 4));
        for (int b = 0; b < 16; b++) {
            int x = mx * 4 + (b & 1) + (b >> 2 & 1) * 2;
            int y = my * 4 + (b >> 1 & 1) + (b >> 3 & 1) * 2;
            int total = 0;
            if (lumaAc) {
                for (int i = 1; i < 16; i++) scan[i - 1] = levels[b][ZIGZAG[i]];
                total = residual(15, contextY(x, y));
            }
            countY[y * mbw * 4 + x] = (byte) total;
        }
        writeChroma(mx, my);
    }

    private void predictLuma(int mx, int my, int mode) {
        int x = mx * 16, y = my * 16;
        if (mode == 0) {
            for (int i = 0; i < 256; i++) predY[i] = recY[(y - 1) * stride + x + (i & 15)] & 255;
        } else if (mode == 1) {
            for (int i = 0; i < 256; i++) predY[i] = recY[(y + (i >> 4)) * stride + x - 1] & 255;
        } else {
            int sum = 0, n = 0;
            if (my > 0) {
                for (int i = 0; i < 16; i++) sum += recY[(y - 1) * stride + x + i] & 255;
                n += 16;
            }
            if (mx > 0) {
                for (int i = 0; i < 16; i++) sum += recY[(y + i) * stride + x - 1] & 255;
                n += 16;
            }
            Arrays.fill(predY, n == 0 ? 128 : (sum + n / 2) / n);
        }
    }

    /** Chroma DC prediction works on each quarter with its own rule about which edge to use. */
    private void predictChroma(int mx, int my, int c) {
        int x = mx * 8, y = my * 8;
        byte[] rec = recC[c];
        for (int qy = 0; qy < 2; qy++) {
            for (int qx = 0; qx < 2; qx++) {
                int top = 0, left = 0;
                if (my > 0) for (int i = 0; i < 4; i++) top += rec[(y - 1) * chromaStride + x + qx * 4 + i] & 255;
                if (mx > 0) for (int i = 0; i < 4; i++) left += rec[(y + qy * 4 + i) * chromaStride + x - 1] & 255;
                boolean hasTop = my > 0, hasLeft = mx > 0;
                int v;
                if (qx == qy && hasTop && hasLeft) v = top + left + 4 >> 3;
                else if (qx == 1 && qy == 0) v = hasTop ? top + 2 >> 2 : hasLeft ? left + 2 >> 2 : 128;
                else if (qx == 0 && qy == 1) v = hasLeft ? left + 2 >> 2 : hasTop ? top + 2 >> 2 : 128;
                else v = hasLeft ? left + 2 >> 2 : hasTop ? top + 2 >> 2 : 128;
                for (int j = 0; j < 4; j++) {
                    Arrays.fill(predC[c], (qy * 4 + j) * 8 + qx * 4, (qy * 4 + j) * 8 + qx * 4 + 4, v);
                }
            }
        }
    }

    // ---- colour, shared by both kinds ------------------------------------------------------

    /** Transforms, quantises and rebuilds both colour planes against predC. */
    private void chroma(int mx, int my, int thirds) {
        boolean anyDc = false, anyAc = false;
        int shift = 16 + chromaQp / 6;
        int round = 2 * ((1 << (15 + chromaQp / 6)) / thirds);
        int scale = MF[chromaQp % 6][0];
        for (int c = 0; c < 2; c++) {
            int[] d = chromaDc[c];
            for (int b = 0; b < 4; b++) {
                forward(sourceC[c], chromaStride, mx * 8 + (b & 1) * 4, my * 8 + (b >> 1) * 4, predC[c], 8,
                        (b & 1) * 4, (b >> 1) * 4);
                d[b] = block[0];
                anyAc |= quantise(chromaLevels[c][b], chromaQp, 1, thirds);
            }
            two(d);
            for (int i = 0; i < 4; i++) {
                int level = Math.min(2000, (int) ((Math.abs((long) d[i]) * scale + round) >> shift));
                d[i] = d[i] < 0 ? -level : level;
                anyDc |= level != 0;
            }
        }
        chromaPattern = anyAc ? 2 : anyDc ? 1 : 0;
        int ls = V[chromaQp % 6][0] * 16;
        int[] back = new int[4];
        for (int c = 0; c < 2; c++) {
            System.arraycopy(chromaDc[c], 0, back, 0, 4);
            two(back);
            for (int i = 0; i < 4; i++) back[i] = (back[i] * ls << chromaQp / 6) >> 5;
            for (int b = 0; b < 4; b++) {
                dequantise(chromaLevels[c][b], chromaQp, 1);
                block[0] = back[b];
                rebuild(recC[c], chromaStride, mx * 8 + (b & 1) * 4, my * 8 + (b >> 1) * 4, predC[c], 8,
                        (b & 1) * 4, (b >> 1) * 4);
            }
        }
    }

    private static void two(int[] d) {
        int a = d[0] + d[1], b = d[0] - d[1], c = d[2] + d[3], e = d[2] - d[3];
        d[0] = a + c;
        d[1] = b + e;
        d[2] = a - c;
        d[3] = b - e;
    }

    private void writeChroma(int mx, int my) {
        if (chromaPattern > 0) {
            for (int c = 0; c < 2; c++) {
                System.arraycopy(chromaDc[c], 0, scan, 0, 4);
                residual(4, -1);
            }
        }
        for (int c = 0; c < 2; c++) {
            for (int b = 0; b < 4; b++) {
                int x = mx * 2 + (b & 1);
                int y = my * 2 + (b >> 1);
                int total = 0;
                if (chromaPattern == 2) {
                    for (int i = 1; i < 16; i++) scan[i - 1] = chromaLevels[c][b][ZIGZAG[i]];
                    total = residual(15, context(countC[c], mbw * 2, x, y));
                }
                countC[c][y * mbw * 2 + x] = (byte) total;
            }
        }
    }

    // ---- pictures built from the one before ------------------------------------------------

    private static int median(int a, int b, int c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    private int predictedX;
    private int predictedY;
    private int skipX;
    private int skipY;

    /** The movement a player expects for this macroblock, from its neighbours. */
    private void predictMovement(int mx, int my) {
        int mb = my * mbw + mx;
        boolean hasA = mx > 0, hasB = my > 0;
        int c = my > 0 && mx + 1 < mbw ? mb - mbw + 1 : my > 0 && mx > 0 ? mb - mbw - 1 : -1;
        boolean refA = hasA && inter[mb - 1];
        boolean refB = hasB && inter[mb - mbw];
        boolean refC = c >= 0 && inter[c];
        int ax = refA ? mvx[mb - 1] : 0, ay = refA ? mvy[mb - 1] : 0;
        int bx = refB ? mvx[mb - mbw] : 0, by = refB ? mvy[mb - mbw] : 0;
        int cx = refC ? mvx[c] : 0, cy = refC ? mvy[c] : 0;
        int matching = (refA ? 1 : 0) + (refB ? 1 : 0) + (refC ? 1 : 0);
        if (!hasB && c < 0 && hasA) {
            predictedX = ax;
            predictedY = ay;
        } else if (matching == 1) {
            predictedX = refA ? ax : refB ? bx : cx;
            predictedY = refA ? ay : refB ? by : cy;
        } else {
            predictedX = median(ax, bx, cx);
            predictedY = median(ay, by, cy);
        }
        boolean still = !hasA || !hasB || refA && ax == 0 && ay == 0 || refB && bx == 0 && by == 0;
        skipX = still ? 0 : predictedX;
        skipY = still ? 0 : predictedY;
    }

    private int movedDifference(int mx, int my, int dx, int dy, int stopAt) {
        int x = mx * 16, y = my * 16, sum = 0;
        int right = stride - 1, bottom = mbh * 16 - 1;
        boolean inside = x + dx >= 0 && y + dy >= 0 && x + dx + 15 <= right && y + dy + 15 <= bottom;
        for (int j = 0; j < 16 && sum < stopAt; j++) {
            int s = (y + j) * stride + x;
            if (inside) {
                int r = (y + j + dy) * stride + x + dx;
                for (int i = 0; i < 16; i++) sum += Math.abs((sourceY[s + i] & 255) - (refY[r + i] & 255));
            } else {
                int r = Math.max(0, Math.min(bottom, y + j + dy)) * stride;
                for (int i = 0; i < 16; i++) {
                    sum += Math.abs((sourceY[s + i] & 255) - (refY[r + Math.max(0, Math.min(right, x + i + dx))] & 255));
                }
            }
        }
        return sum;
    }

    private int bestX;
    private int bestY;
    private int bestCost;

    private void tryMovement(int mx, int my, int dx, int dy) {
        if (Math.abs(dx) > 96 || Math.abs(dy) > 96 || dx == bestX && dy == bestY) return;
        int penalty = (Math.abs(dx - predictedX) + Math.abs(dy - predictedY)) * 4;
        int cost = movedDifference(mx, my, dx, dy, bestCost - penalty) + penalty;
        if (cost < bestCost) {
            bestCost = cost;
            bestX = dx;
            bestY = dy;
        }
    }

    private void search(int mx, int my) {
        int mb = my * mbw + mx;
        bestX = predictedX;
        bestY = predictedY;
        bestCost = movedDifference(mx, my, bestX, bestY, Integer.MAX_VALUE);
        tryMovement(mx, my, 0, 0);
        tryMovement(mx, my, skipX, skipY);
        tryMovement(mx, my, lastX[mb], lastY[mb]);
        if (mx > 0) tryMovement(mx, my, mvx[mb - 1], mvy[mb - 1]);
        if (my > 0) tryMovement(mx, my, mvx[mb - mbw], mvy[mb - mbw]);
        if (bestCost < 512) return;
        for (int step = 8; step > 0; step >>= 1) {
            for (int again = 0; again < 8; again++) {
                int x = bestX, y = bestY;
                tryMovement(mx, my, x + step, y);
                tryMovement(mx, my, x - step, y);
                tryMovement(mx, my, x, y + step);
                tryMovement(mx, my, x, y - step);
                if (x == bestX && y == bestY) break;
            }
        }
    }

    private void predictMoved(int mx, int my, int dx, int dy) {
        int right = stride - 1, bottom = mbh * 16 - 1;
        for (int j = 0; j < 16; j++) {
            int row = Math.max(0, Math.min(bottom, my * 16 + j + dy)) * stride;
            for (int i = 0; i < 16; i++) predY[j * 16 + i] = refY[row + Math.max(0, Math.min(right, mx * 16 + i + dx))] & 255;
        }
        // Colour has half the size, so an odd movement lands between two pixels.
        int fx = (dx & 1) * 4, fy = (dy & 1) * 4;
        int cr = chromaStride - 1, cb = mbh * 8 - 1;
        for (int c = 0; c < 2; c++) {
            byte[] ref = refC[c];
            for (int j = 0; j < 8; j++) {
                int y0 = my * 8 + j + (dy >> 1);
                int row0 = Math.max(0, Math.min(cb, y0)) * chromaStride;
                int row1 = Math.max(0, Math.min(cb, y0 + 1)) * chromaStride;
                for (int i = 0; i < 8; i++) {
                    int x0 = mx * 8 + i + (dx >> 1);
                    int a = Math.max(0, Math.min(cr, x0)), b = Math.max(0, Math.min(cr, x0 + 1));
                    predC[c][j * 8 + i] = (8 - fx) * (8 - fy) * (ref[row0 + a] & 255) + fx * (8 - fy) * (ref[row0 + b] & 255)
                            + (8 - fx) * fy * (ref[row1 + a] & 255) + fx * fy * (ref[row1 + b] & 255) + 32 >> 6;
                }
            }
        }
    }

    /** One macroblock of a following picture. True when it needs no data at all. */
    private boolean predicted(int mx, int my, int skipped) {
        int mb = my * mbw + mx;
        predictMovement(mx, my);

        // A block that hardly changed is copied as it is, without any work on it.
        if (movedDifference(mx, my, skipX, skipY, 384) < 384) {
            predictMoved(mx, my, skipX, skipY);
            keep(mx, my);
            inter[mb] = true;
            mvx[mb] = skipX;
            mvy[mb] = skipY;
            clearCounts(mx, my);
            return true;
        }
        search(mx, my);

        // Something new on screen is drawn better from its neighbours.
        if (bestCost > 2048) {
            int best = Integer.MAX_VALUE;
            for (int mode = 0; mode < 3; mode++) {
                if (mode == 0 && my == 0 || mode == 1 && mx == 0) continue;
                predictLuma(mx, my, mode);
                best = Math.min(best, difference(mx, my));
            }
            if (best + 512 < bestCost) {
                bits.ue(skipped);
                bits.ue(5 + intraType(mx, my));
                intra(mx, my);
                return false;
            }
        }

        predictMoved(mx, my, bestX, bestY);
        int pattern = 0;
        for (int b = 0; b < 16; b++) {
            int bx = (b & 1) + (b >> 2 & 1) * 2;
            int by = (b >> 1 & 1) + (b >> 3 & 1) * 2;
            forward(sourceY, stride, mx * 16 + bx * 4, my * 16 + by * 4, predY, 16, bx * 4, by * 4);
            if (quantise(levels[b], qp, 0, 6)) pattern |= 1 << (b >> 2);
        }
        for (int b = 0; b < 16; b++) {
            int bx = (b & 1) + (b >> 2 & 1) * 2;
            int by = (b >> 1 & 1) + (b >> 3 & 1) * 2;
            dequantise(levels[b], qp, 0);
            rebuild(recY, stride, mx * 16 + bx * 4, my * 16 + by * 4, predY, 16, bx * 4, by * 4);
        }
        chroma(mx, my, 6);
        pattern |= chromaPattern << 4;

        inter[mb] = true;
        mvx[mb] = bestX;
        mvy[mb] = bestY;
        if (pattern == 0 && bestX == skipX && bestY == skipY) {
            clearCounts(mx, my);
            return true;
        }
        bits.ue(skipped);
        bits.ue(0);                               // one movement for the whole block
        bits.se((bestX - predictedX) * 4);
        bits.se((bestY - predictedY) * 4);
        bits.ue(H264Tables.INTER_CBP_CODE[pattern]);
        if (pattern != 0) bits.se(0);
        for (int b = 0; b < 16; b++) {
            int x = mx * 4 + (b & 1) + (b >> 2 & 1) * 2;
            int y = my * 4 + (b >> 1 & 1) + (b >> 3 & 1) * 2;
            int total = 0;
            if ((pattern & 1 << (b >> 2)) != 0) {
                for (int i = 0; i < 16; i++) scan[i] = levels[b][ZIGZAG[i]];
                total = residual(16, contextY(x, y));
            }
            countY[y * mbw * 4 + x] = (byte) total;
        }
        writeChroma(mx, my);
        return false;
    }

    private void clearCounts(int mx, int my) {
        for (int j = 0; j < 4; j++) {
            Arrays.fill(countY, (my * 4 + j) * mbw * 4 + mx * 4, (my * 4 + j) * mbw * 4 + mx * 4 + 4, (byte) 0);
        }
        for (int c = 0; c < 2; c++) {
            for (int j = 0; j < 2; j++) {
                countC[c][(my * 2 + j) * mbw * 2 + mx * 2] = 0;
                countC[c][(my * 2 + j) * mbw * 2 + mx * 2 + 1] = 0;
            }
        }
    }

    /** The prediction becomes the picture. */
    private void keep(int mx, int my) {
        for (int j = 0; j < 16; j++) {
            for (int i = 0; i < 16; i++) recY[(my * 16 + j) * stride + mx * 16 + i] = (byte) predY[j * 16 + i];
        }
        for (int c = 0; c < 2; c++) {
            for (int j = 0; j < 8; j++) {
                for (int i = 0; i < 8; i++) recC[c][(my * 8 + j) * chromaStride + mx * 8 + i] = (byte) predC[c][j * 8 + i];
            }
        }
    }

    // ---- transforms ------------------------------------------------------------------------

    private int difference(int mx, int my) {
        int sum = 0;
        for (int j = 0; j < 16; j++) {
            int row = (my * 16 + j) * stride + mx * 16;
            for (int i = 0; i < 16; i++) sum += Math.abs((sourceY[row + i] & 255) - predY[j * 16 + i]);
        }
        return sum;
    }

    /** 4x4 transform of source minus prediction into "block". */
    private void forward(byte[] source, int sourceStride, int x, int y, int[] pred, int predStride, int px, int py) {
        int[] b = block;
        for (int j = 0; j < 4; j++) {
            int s = (y + j) * sourceStride + x;
            int p = (py + j) * predStride + px;
            int a = (source[s] & 255) - pred[p], c = (source[s + 1] & 255) - pred[p + 1];
            int d = (source[s + 2] & 255) - pred[p + 2], e = (source[s + 3] & 255) - pred[p + 3];
            int s0 = a + e, s1 = c + d, d0 = a - e, d1 = c - d;
            b[j * 4] = s0 + s1;
            b[j * 4 + 1] = 2 * d0 + d1;
            b[j * 4 + 2] = s0 - s1;
            b[j * 4 + 3] = d0 - 2 * d1;
        }
        for (int i = 0; i < 4; i++) {
            int a = b[i], c = b[4 + i], d = b[8 + i], e = b[12 + i];
            int s0 = a + e, s1 = c + d, d0 = a - e, d1 = c - d;
            b[i] = s0 + s1;
            b[4 + i] = 2 * d0 + d1;
            b[8 + i] = s0 - s1;
            b[12 + i] = d0 - 2 * d1;
        }
    }

    /** Divides "block" into levels. Returns whether any from "first" on is not zero. */
    private boolean quantise(int[] out, int q, int first, int thirds) {
        int shift = 15 + q / 6;
        int round = (1 << shift) / thirds;
        int[] scale = MF[q % 6];
        boolean any = false;
        for (int i = first; i < 16; i++) {
            int v = block[i];
            int level = Math.min(2000, (Math.abs(v) * scale[KIND[i]] + round) >> shift);
            out[i] = v < 0 ? -level : level;
            any |= level != 0;
        }
        return any;
    }

    private void dequantise(int[] in, int q, int first) {
        int[] scale = V[q % 6];
        for (int i = first; i < 16; i++) block[i] = in[i] * scale[KIND[i]] << q / 6;
    }

    /** Inverse transform of "block", added to the prediction. */
    private void rebuild(byte[] to, int toStride, int x, int y, int[] pred, int predStride, int px, int py) {
        int[] b = block;
        for (int j = 0; j < 16; j += 4) {
            int e0 = b[j] + b[j + 2], e1 = b[j] - b[j + 2];
            int e2 = (b[j + 1] >> 1) - b[j + 3], e3 = b[j + 1] + (b[j + 3] >> 1);
            b[j] = e0 + e3;
            b[j + 1] = e1 + e2;
            b[j + 2] = e1 - e2;
            b[j + 3] = e0 - e3;
        }
        for (int i = 0; i < 4; i++) {
            int e0 = b[i] + b[8 + i], e1 = b[i] - b[8 + i];
            int e2 = (b[4 + i] >> 1) - b[12 + i], e3 = b[4 + i] + (b[12 + i] >> 1);
            b[i] = e0 + e3;
            b[4 + i] = e1 + e2;
            b[8 + i] = e1 - e2;
            b[12 + i] = e0 - e3;
        }
        for (int j = 0; j < 4; j++) {
            int at = (y + j) * toStride + x;
            int p = (py + j) * predStride + px;
            for (int i = 0; i < 4; i++) {
                to[at + i] = (byte) Math.max(0, Math.min(255, pred[p + i] + (b[j * 4 + i] + 32 >> 6)));
            }
        }
    }

    private static void hadamard(int[] m) {
        for (int j = 0; j < 16; j += 4) {
            int a = m[j] + m[j + 1], b = m[j] - m[j + 1], c = m[j + 2] + m[j + 3], d = m[j + 2] - m[j + 3];
            m[j] = a + c;
            m[j + 1] = a - c;
            m[j + 2] = b - d;
            m[j + 3] = b + d;
        }
        for (int i = 0; i < 4; i++) {
            int a = m[i] + m[4 + i], b = m[i] - m[4 + i], c = m[8 + i] + m[12 + i], d = m[8 + i] - m[12 + i];
            m[i] = a + c;
            m[4 + i] = a - c;
            m[8 + i] = b - d;
            m[12 + i] = b + d;
        }
    }

    // ---- variable length codes -------------------------------------------------------------

    private int contextY(int x, int y) {
        return context(countY, mbw * 4, x, y);
    }

    private static int context(byte[] counts, int across, int x, int y) {
        int a = x > 0 ? counts[y * across + x - 1] : -1;
        int b = y > 0 ? counts[(y - 1) * across + x] : -1;
        if (a >= 0 && b >= 0) return a + b + 1 >> 1;
        return a >= 0 ? a : Math.max(b, 0);
    }

    /** Writes the "max" values in scan[] with CAVLC; context -1 means the chroma averages. */
    private int residual(int max, int context) {
        int total = 0, zeros = 0, last = -1;
        for (int i = max - 1; i >= 0; i--) {
            if (scan[i] != 0) {
                if (last >= 0) run[total - 1] = last - i - 1;
                else zeros = i;
                value[total++] = scan[i];
                last = i;
            }
        }
        // zeros: how many zeros lie below the highest value.
        if (total > 0) zeros = zeros + 1 - total;
        int ones = 0;
        while (ones < total && ones < 3 && Math.abs(value[ones]) == 1) ones++;

        int index = total * 4 + ones;
        if (context < 0) {
            bits.put(H264Tables.CHROMA_TOKEN_BITS[index], H264Tables.CHROMA_TOKEN_LEN[index]);
        } else {
            int table = context < 2 ? 0 : context < 4 ? 1 : context < 8 ? 2 : 3;
            bits.put(H264Tables.TOKEN_BITS[table][index], H264Tables.TOKEN_LEN[table][index]);
        }
        if (total == 0) return 0;
        for (int i = 0; i < ones; i++) bits.put(value[i] < 0 ? 1 : 0, 1);

        int suffix = total > 10 && ones < 3 ? 1 : 0;
        for (int i = ones; i < total; i++) {
            int level = value[i];
            int code = level > 0 ? 2 * level - 2 : -2 * level - 1;
            if (i == ones && ones < 3) code -= 2;
            if (suffix == 0) {
                if (code < 14) {
                    bits.put(1, code + 1);
                } else if (code < 30) {
                    bits.put(1, 15);
                    bits.put(code - 14, 4);
                } else {
                    bits.put(1, 16);
                    bits.put(code - 30, 12);
                }
            } else if (code < 15 << suffix) {
                bits.put(1, (code >> suffix) + 1);
                bits.put(code, suffix);
            } else {
                bits.put(1, 16);
                bits.put(code - (15 << suffix), 12);
            }
            if (suffix == 0) suffix = 1;
            if (Math.abs(level) > 3 << suffix - 1 && suffix < 6) suffix++;
        }

        if (total < max) {
            if (context < 0) {
                bits.put(H264Tables.CHROMA_ZEROS_BITS[total - 1][zeros], H264Tables.CHROMA_ZEROS_LEN[total - 1][zeros]);
            } else {
                bits.put(H264Tables.ZEROS_BITS[total - 1][zeros], H264Tables.ZEROS_LEN[total - 1][zeros]);
            }
        }
        for (int i = 0; i < total - 1 && zeros > 0; i++) {
            int table = Math.min(zeros, 7) - 1;
            bits.put(H264Tables.RUN_BITS[table][run[i]], H264Tables.RUN_LEN[table][run[i]]);
            zeros -= run[i];
        }
        return total;
    }
}
