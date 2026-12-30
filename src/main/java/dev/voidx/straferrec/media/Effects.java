package dev.voidx.straferrec.media;

/** Picture effects on RGBA pixels held in an int array (red in the lowest byte). Plain Java. */
public final class Effects {
    private final int width;
    private final int height;
    private int[] scratch;

    public Effects(int width, int height) {
        this.width = width;
        this.height = height;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    /** Colour matrix: saturation, contrast, brightness and per-channel tint. */
    private static void grade(int[] p, float sat, float contrast, float bright, float r, float g, float b) {
        float[] weight = {0.299f, 0.587f, 0.114f};
        float[] tint = {r, g, b};
        int[] m = new int[9];
        int[] offset = new int[3];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                float v = weight[col] * (1 - sat) + (row == col ? sat : 0);
                m[row * 3 + col] = Math.round(v * contrast * 1024);
            }
            offset[row] = Math.round(128 * (1 - contrast) + bright + tint[row]);
        }
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int x = c & 255, y = c >> 8 & 255, z = c >> 16 & 255;
            int nr = clamp(((m[0] * x + m[1] * y + m[2] * z) >> 10) + offset[0]);
            int ng = clamp(((m[3] * x + m[4] * y + m[5] * z) >> 10) + offset[1]);
            int nb = clamp(((m[6] * x + m[7] * y + m[8] * z) >> 10) + offset[2]);
            p[i] = 0xFF000000 | nb << 16 | ng << 8 | nr;
        }
    }

    /** Index into Project.LOOKS. */
    public void look(int[] p, int look) {
        switch (look) {
            case 1 -> grade(p, 0.9f, 1.12f, 0, 8, 0, -6);      // cinematic
            case 2 -> grade(p, 1.45f, 1.08f, 0, 0, 0, 0);      // vivid
            case 3 -> grade(p, 1, 1, 0, 18, 4, -18);           // warm
            case 4 -> grade(p, 1, 1, 0, -18, 0, 20);           // cold
            case 5 -> grade(p, 0, 1.1f, 0, 0, 0, 0);           // black and white
            case 6 -> grade(p, 0, 1, 0, 30, 12, -14);          // sepia
            default -> { }
        }
    }

    /** Index into Project.SHADERS. */
    public void shader(int[] p, int shader) {
        switch (shader) {
            case 1 -> glow(p, 190, 200);
            case 2 -> {
                glow(p, 120, 160);
                grade(p, 1.2f, 0.95f, 8, 4, 0, 6);
            }
            case 3 -> vignette(p);
            case 4 -> {
                sharpen(p);
                grade(p, 1.15f, 1.08f, 0, 0, 0, 0);
            }
            case 5 -> {
                grade(p, 0.7f, 1.05f, -28, -18, -4, 24);
                vignette(p);
            }
            case 6 -> grade(p, 1.2f, 1.02f, 4, 22, 8, -22);
            default -> { }
        }
    }

    /** Darkens by this factor, 0 to 256. */
    public void dim(int[] p, int factor) {
        if (factor >= 256) return;
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int rb = ((c & 0x00FF00FF) * factor >>> 8) & 0x00FF00FF;
            int g = ((c & 0x0000FF00) * factor >>> 8) & 0x0000FF00;
            p[i] = 0xFF000000 | rb | g;
        }
    }

    /** Motion blur: mixes in the previous picture, keeping (level / (level + 1)) of it. */
    public void trail(int[] p, int[] previous, int level) {
        int old = 256 * level / (level + 1);
        int now = 256 - old;
        for (int i = 0; i < p.length; i++) {
            int a = p[i], b = previous[i];
            int rb = ((a & 0x00FF00FF) * now + (b & 0x00FF00FF) * old >>> 8) & 0x00FF00FF;
            int g = ((a & 0x0000FF00) * now + (b & 0x0000FF00) * old >>> 8) & 0x0000FF00;
            p[i] = 0xFF000000 | rb | g;
        }
    }

    private void vignette(int[] p) {
        long cx = width / 2, cy = height / 2;
        long far = cx * cx + cy * cy;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                long d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                int f = (int) (256 - 170 * d / far);
                int c = p[y * width + x];
                int rb = ((c & 0x00FF00FF) * f >>> 8) & 0x00FF00FF;
                int g = ((c & 0x0000FF00) * f >>> 8) & 0x0000FF00;
                p[y * width + x] = 0xFF000000 | rb | g;
            }
        }
    }

    private void sharpen(int[] p) {
        if (scratch == null) scratch = new int[width * height];
        System.arraycopy(p, 0, scratch, 0, p.length);
        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                int i = y * width + x;
                int out = 0xFF000000;
                for (int shift = 0; shift < 24; shift += 8) {
                    int v = (scratch[i] >> shift & 255) * 8
                            - (scratch[i - 1] >> shift & 255) - (scratch[i + 1] >> shift & 255)
                            - (scratch[i - width] >> shift & 255) - (scratch[i + width] >> shift & 255);
                    out |= clamp(v >> 2) << shift;
                }
                p[i] = out;
            }
        }
    }

    /** Light bleeds out of bright areas. Works on a picture eight times smaller. */
    private void glow(int[] p, int threshold, int strength) {
        int w = (width + 7) / 8, h = (height + 7) / 8;
        int[][] small = new int[3][w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = p[Math.min(height - 1, y * 8 + 4) * width + Math.min(width - 1, x * 8 + 4)];
                int r = c & 255, g = c >> 8 & 255, b = c >> 16 & 255;
                if ((r * 3 + g * 6 + b) / 10 > threshold) {
                    small[0][y * w + x] = r;
                    small[1][y * w + x] = g;
                    small[2][y * w + x] = b;
                }
            }
        }
        for (int[] channel : small) blur(channel, w, h);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int s = (y / 8) * w + x / 8;
                int c = p[y * width + x];
                int out = 0xFF000000;
                for (int i = 0; i < 3; i++) {
                    int v = c >> i * 8 & 255;
                    int light = small[i][s] * strength >> 8;
                    out |= (v + ((255 - v) * light >> 8)) << i * 8;
                }
                p[y * width + x] = out;
            }
        }
    }

    private static void blur(int[] data, int w, int h) {
        int[] copy = new int[data.length];
        for (int pass = 0; pass < 3; pass++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    copy[i] = (data[i] * 2 + data[x > 0 ? i - 1 : i] + data[x < w - 1 ? i + 1 : i]) >> 2;
                }
            }
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    data[i] = (copy[i] * 2 + copy[y > 0 ? i - w : i] + copy[y < h - 1 ? i + w : i]) >> 2;
                }
            }
        }
    }

    /** The game's 16x16 sheet of 8x8 letters. */
    public static final class Font {
        private final boolean[] ink;
        private final int cell;
        private final int[] advance = new int[256];

        public Font(int[] sheet, int sheetWidth) {
            cell = sheetWidth / 16;
            ink = new boolean[sheet.length];
            for (int i = 0; i < sheet.length; i++) ink[i] = (sheet[i] >>> 24) > 127;
            for (int c = 0; c < 256; c++) {
                int widest = -1;
                for (int x = 0; x < cell; x++) {
                    for (int y = 0; y < cell; y++) if (dot(c, x, y)) widest = Math.max(widest, x);
                }
                advance[c] = widest < 0 ? cell / 2 : widest + 1 + Math.max(1, cell / 8);
            }
        }

        private boolean dot(int c, int x, int y) {
            return ink[(c / 16 * cell + y) * cell * 16 + c % 16 * cell + x];
        }

        private static int letter(char c) {
            return c < 128 ? c : '?';
        }
    }

    /** style: 0 shadow, 1 plain, 2 box. position: 0 top, 1 middle, 2 bottom. rgb is 0xRRGGBB. */
    public void text(int[] p, Font font, String text, int size, int position, int rgb, int style) {
        int wide = 0;
        for (char c : text.toCharArray()) wide += font.advance[Font.letter(c)];
        if (wide == 0) return;
        int scale = Math.max(1, height * (size + 1) * 8 / (240 * font.cell));
        while (scale > 1 && wide * scale > width * 9 / 10) scale--;
        int tall = font.cell * scale;
        int x = (width - wide * scale) / 2;
        int y = position == 0 ? height / 14 : position == 1 ? (height - tall) / 2 : height - height / 14 - tall;
        int colour = 0xFF000000 | (rgb & 0xFF) << 16 | (rgb & 0xFF00) | rgb >> 16 & 0xFF;
        if (style == 2) rect(p, x - scale * 2, y - scale * 2, wide * scale + scale * 4, tall + scale * 4, 0xFF181818);
        if (style == 0) letters(p, font, text, x + scale, y + scale, scale, 0xFF202020);
        letters(p, font, text, x, y, scale, colour);
    }

    private void letters(int[] p, Font font, String text, int x, int y, int scale, int colour) {
        for (char ch : text.toCharArray()) {
            int c = Font.letter(ch);
            for (int gy = 0; gy < font.cell; gy++) {
                for (int gx = 0; gx < font.cell; gx++) {
                    if (font.dot(c, gx, gy)) rect(p, x + gx * scale, y + gy * scale, scale, scale, colour);
                }
            }
            x += font.advance[c] * scale;
        }
    }

    private void rect(int[] p, int x, int y, int w, int h, int colour) {
        for (int j = Math.max(0, y); j < Math.min(height, y + h); j++) {
            for (int i = Math.max(0, x); i < Math.min(width, x + w); i++) p[j * width + i] = colour;
        }
    }

    /** A logo in the top right corner, one sixth of the width. */
    public void logo(int[] p, int[] logo, int logoWidth, int logoHeight) {
        int w = width / 6;
        int h = Math.max(1, logoHeight * w / logoWidth);
        int left = width - w - width / 40;
        int top = height / 40;
        for (int y = 0; y < h && top + y < height; y++) {
            for (int x = 0; x < w; x++) {
                int s = logo[y * logoHeight / h * logoWidth + x * logoWidth / w];
                int a = s >>> 24;
                if (a == 0) continue;
                int i = (top + y) * width + left + x;
                int d = p[i];
                int out = 0xFF000000;
                for (int shift = 0; shift < 24; shift += 8) {
                    out |= (((s >> shift & 255) * a + (d >> shift & 255) * (255 - a)) / 255) << shift;
                }
                p[i] = out;
            }
        }
    }
}
