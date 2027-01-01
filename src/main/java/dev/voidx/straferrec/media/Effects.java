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
            case 7 -> teal(p);
            case 8 -> grade(p, 0.75f, 0.85f, 14, 6, 2, -4);    // faded
            case 9 -> grade(p, 1.25f, 1.28f, -4, 0, 0, 0);     // punchy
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

    /**
     * style: 0 shadow, 1 plain, 2 box, 3 outline. position: 0 top, 1 middle, 2 bottom. rgb is
     * 0xRRGGBB. shift is in pixels, grow enlarges the letters, alpha is 0 to 256.
     */
    public void text(int[] p, Font font, String text, int size, int position, int rgb, int style,
                     int shiftX, int shiftY, double grow, int alpha) {
        int wide = 0;
        for (char c : text.toCharArray()) wide += font.advance[Font.letter(c)];
        if (wide == 0 || alpha <= 0) return;
        // Tall videos have little width, so the shorter side decides the letter size.
        int side = Math.min(height, width * 9 / 16 + height / 4);
        int scale = Math.max(1, side * (size + 1) * 8 / (240 * font.cell));
        while (scale > 1 && wide * scale > width * 9 / 10) scale--;
        scale = Math.max(1, (int) Math.round(scale * grow));
        int tall = font.cell * scale;
        int x = (width - wide * scale) / 2 + shiftX;
        int y = (position == 0 ? height / 14 : position == 1 ? (height - tall) / 2 : height - height / 14 - tall)
                + shiftY;
        int colour = 0xFF000000 | (rgb & 0xFF) << 16 | (rgb & 0xFF00) | rgb >> 16 & 0xFF;
        int[] before = alpha < 256 ? p.clone() : null;
        if (style == 2) rect(p, x - scale * 2, y - scale * 2, wide * scale + scale * 4, tall + scale * 4, 0xFF181818);
        if (style == 0) letters(p, font, text, x + scale, y + scale, scale, 0xFF202020);
        if (style == 3) {
            int edge = rgb == 0x101010 ? 0xFFFFFFFF : 0xFF000000;
            int d = Math.max(1, scale * font.cell / 8);
            for (int dy = -d; dy <= d; dy += d) {
                for (int dx = -d; dx <= d; dx += d) {
                    if (dx != 0 || dy != 0) letters(p, font, text, x + dx, y + dy, scale, edge);
                }
            }
        }
        letters(p, font, text, x, y, scale, colour);
        if (before != null) mix(p, before, 256 - alpha);
    }

    /** Blends "other" into p; amount 0 keeps p, 256 takes other. */
    public void mix(int[] p, int[] other, int amount) {
        if (amount <= 0) return;
        int keep = 256 - Math.min(256, amount);
        int take = 256 - keep;
        for (int i = 0; i < p.length; i++) {
            int a = p[i], b = other[i];
            int rb = ((a & 0x00FF00FF) * keep + (b & 0x00FF00FF) * take >>> 8) & 0x00FF00FF;
            int g = ((a & 0x0000FF00) * keep + (b & 0x0000FF00) * take >>> 8) & 0x0000FF00;
            p[i] = 0xFF000000 | rb | g;
        }
    }

    /** Brightness, contrast, saturation and warmth, each -100 to 100. */
    public void adjust(int[] p, int brightness, int contrast, int saturation, int warmth) {
        if (brightness == 0 && contrast == 0 && saturation == 0 && warmth == 0) return;
        grade(p, 1 + saturation / 100f, 1 + contrast / 140f, brightness * 0.9f, warmth * 0.35f, warmth * 0.05f,
                -warmth * 0.35f);
    }

    private static void teal(int[] p) {
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int r = c & 255, g = c >> 8 & 255, b = c >> 16 & 255;
            int push = ((r * 3 + g * 6 + b) / 10 - 112) / 4;
            p[i] = 0xFF000000 | clamp(b - push) << 16 | clamp(g + Math.abs(push) / 6) << 8 | clamp(r + push);
        }
    }

    /** Index into Project.EFFECTS; strength 1 to 3; frame drives the moving effects. */
    public void effect(int[] p, int effect, int strength, int frame) {
        int k = Math.max(1, Math.min(3, strength));
        int unit = Math.max(1, height / 240);
        switch (effect) {
            case 1 -> soften(p, k * 2 * unit);
            case 2 -> pixelate(p, (k * 4 + 2) * unit);
            case 3 -> {
                vignette(p);
                if (k == 3) vignette(p);
            }
            case 4 -> {
                int random = frame * 7919 + 17;
                int range = k * 18;
                for (int i = 0; i < p.length; i++) {
                    random = random * 1103515245 + 12345;
                    int n = (random >>> 16) % (range * 2 + 1) - range;
                    int c = p[i];
                    p[i] = 0xFF000000 | clamp((c >> 16 & 255) + n) << 16 | clamp((c >> 8 & 255) + n) << 8
                            | clamp((c & 255) + n);
                }
            }
            case 5 -> {
                int[] from = copy(p);
                int random = (frame / 3) * 31 + 7;
                for (int band = 0; band < k * 3; band++) {
                    random = random * 1103515245 + 12345;
                    int top = (random >>> 8 & 0xFFFF) % height;
                    random = random * 1103515245 + 12345;
                    int shift = (random >>> 8 & 0xFFFF) % (width / 6 + 1) - width / 12;
                    for (int y = top; y < Math.min(height, top + height / 24 + 1); y++) {
                        for (int x = 0; x < width; x++) p[y * width + x] = from[y * width + Math.floorMod(x + shift, width)];
                    }
                }
                split(p, k * 2 * unit);
            }
            case 6 -> split(p, k * 3 * unit);
            case 7 -> {
                int[] from = copy(p);
                int dx = (int) Math.round(Math.sin(frame * 1.7) * k * 4 * unit);
                int dy = (int) Math.round(Math.cos(frame * 2.3) * k * 3 * unit);
                for (int y = 0; y < height; y++) {
                    int sy = Math.max(0, Math.min(height - 1, y + dy));
                    for (int x = 0; x < width; x++) {
                        p[y * width + x] = from[sy * width + Math.max(0, Math.min(width - 1, x + dx))];
                    }
                }
            }
            case 8 -> {
                int bar = height * (4 + k * 3) / 100;
                rect(p, 0, 0, width, bar, 0xFF000000);
                rect(p, 0, height - bar, width, bar, 0xFF000000);
            }
            case 9 -> {
                for (int i = 0; i < k; i++) sharpen(p);
            }
            case 10 -> glow(p, 220 - k * 40, 150 + k * 30);
            case 11 -> {
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width / 2; x++) p[y * width + width - 1 - x] = p[y * width + x];
                }
            }
            case 12 -> {
                for (int i = 0; i < p.length; i++) p[i] ^= 0x00FFFFFF;
            }
            case 13 -> {
                if (frame % (16 - k * 3) < 2) adjust(p, 70, 0, 0, 0);
            }
            default -> { }
        }
    }

    private int[] copy(int[] p) {
        if (scratch == null) scratch = new int[width * height];
        System.arraycopy(p, 0, scratch, 0, p.length);
        return scratch;
    }

    /** Red moves left, blue moves right. */
    private void split(int[] p, int distance) {
        int[] from = copy(p);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int r = from[y * width + Math.min(width - 1, x + distance)] & 0x000000FF;
                int b = from[y * width + Math.max(0, x - distance)] & 0x00FF0000;
                p[i] = 0xFF000000 | b | from[i] & 0x0000FF00 | r;
            }
        }
    }

    public void pixelate(int[] p, int block) {
        if (block < 2) return;
        for (int y = 0; y < height; y += block) {
            int sy = Math.min(height - 1, y + block / 2);
            for (int x = 0; x < width; x += block) {
                rect(p, x, y, block, block, p[sy * width + Math.min(width - 1, x + block / 2)]);
            }
        }
    }

    /** Box blur, done once across and once down. */
    public void soften(int[] p, int radius) {
        if (radius < 1) return;
        line(p, copy(p), width, height, 1, width, radius);
        line(p, copy(p), height, width, width, 1, radius);
    }

    private static void line(int[] to, int[] from, int length, int lines, int step, int nextLine, int radius) {
        int span = radius * 2 + 1;
        for (int l = 0; l < lines; l++) {
            int start = l * nextLine;
            int r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = from[start + Math.max(0, Math.min(length - 1, i)) * step];
                r += c & 255;
                g += c >> 8 & 255;
                b += c >> 16 & 255;
            }
            for (int i = 0; i < length; i++) {
                to[start + i * step] = 0xFF000000 | b / span << 16 | g / span << 8 | r / span;
                int add = from[start + Math.min(length - 1, i + radius + 1) * step];
                int drop = from[start + Math.max(0, i - radius) * step];
                r += (add & 255) - (drop & 255);
                g += (add >> 8 & 255) - (drop >> 8 & 255);
                b += (add >> 16 & 255) - (drop >> 16 & 255);
            }
        }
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

    /** A picture or sticker. percent of the width; spot 0..8 from top left to bottom right. */
    public void logo(int[] p, int[] logo, int logoWidth, int logoHeight, int percent, int spot) {
        int w = Math.max(1, width * percent / 100);
        int h = Math.max(1, logoHeight * w / logoWidth);
        int edge = width / 40;
        int left = spot % 3 == 0 ? edge : spot % 3 == 1 ? (width - w) / 2 : width - w - edge;
        int top = spot / 3 == 0 ? edge : spot / 3 == 1 ? (height - h) / 2 : height - h - edge;
        for (int y = Math.max(0, -top); y < h && top + y < height; y++) {
            for (int x = Math.max(0, -left); x < w && left + x < width; x++) {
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
