package dev.voidx.straferrec.media;

import java.util.ArrayList;
import java.util.List;

/** An edit: video parts plus text, sounds, music and a picture. Plain Java. */
public final class Project {
    public static final String[] LOOKS = {"None", "Cinematic", "Vivid", "Warm", "Cold", "B&W", "Sepia",
            "Teal+Orange", "Faded", "Punchy"};
    public static final String[] SHADERS = {"Off", "Bloom", "Dreamy", "Vignette", "Sharp", "Night", "Golden"};
    public static final String[] EFFECTS = {"None", "Blur", "Pixelate", "Vignette", "Film grain", "Glitch",
            "RGB split", "Shake", "Black bars", "Sharpen", "Glow", "Mirror", "Invert", "Flash"};
    public static final String[] TRANSITIONS = {"None", "Fade", "Flash", "Zoom", "Slide", "Wipe", "Dissolve",
            "Blur"};
    public static final double[] SPEEDS = {0.25, 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4, 6, 8};
    public static final String[] ASPECTS = {"Original", "16:9", "9:16 Shorts", "1:1 Square", "4:5"};
    private static final double[] RATIOS = {0, 16 / 9.0, 9 / 16.0, 1, 4 / 5.0};
    public static final int[] HEIGHTS = {0, 360, 480, 720, 1080};
    public static final int[] RATES = {20, 30, 60};

    public static final class Segment {
        public String file;
        public double in;
        public double out;
        public double speed = 1;
        public int look;
        public int shader;
        public int effect;
        public int strength = 2;      // 1 soft, 2 medium, 3 strong
        public int transition;
        public int blur;
        public int volume = 100;
        public int opacity = 100;
        public int rotate;            // quarter turns clockwise
        public boolean flipH;
        public boolean flipV;
        public int zoom = 100;        // percent
        public int panX;              // -100 to 100
        public int panY;
        public int brightness;        // -100 to 100
        public int contrast;
        public int saturation;
        public int warmth;
        public boolean reverse;
        public boolean freeze;        // shows the picture at "in" for (out - in) seconds
        public boolean fadeIn;        // sound
        public boolean fadeOut;

        public Segment() {}

        public Segment(String file, double in, double out) {
            this.file = file;
            this.in = in;
            this.out = out;
        }

        public double length() {
            return (out - in) / speed;
        }

        public Segment copy() {
            Segment s = new Segment(file, in, out);
            s.speed = speed;
            s.look = look;
            s.shader = shader;
            s.effect = effect;
            s.strength = strength;
            s.transition = transition;
            s.blur = blur;
            s.volume = volume;
            s.opacity = opacity;
            s.rotate = rotate;
            s.flipH = flipH;
            s.flipV = flipV;
            s.zoom = zoom;
            s.panX = panX;
            s.panY = panY;
            s.brightness = brightness;
            s.contrast = contrast;
            s.saturation = saturation;
            s.warmth = warmth;
            s.reverse = reverse;
            s.freeze = freeze;
            s.fadeIn = fadeIn;
            s.fadeOut = fadeOut;
            return s;
        }

        /** True when the recorded picture is used exactly as it is. */
        public boolean plain() {
            return look == 0 && shader == 0 && effect == 0 && transition == 0 && blur == 0 && opacity >= 100
                    && rotate == 0 && !flipH && !flipV && zoom == 100 && brightness == 0 && contrast == 0
                    && saturation == 0 && warmth == 0;
        }
    }

    public static final class Title {
        public String text = "Text";
        public double start;
        public double end;
        public int size = 2;      // 1 small, 2 medium, 3 large, up to 5
        public int position = 2;  // 0 top, 1 middle, 2 bottom
        public int color;         // index into COLORS
        public int font;          // index into FONTS
        public int animation;     // index into ANIMATIONS
        public int moveX;         // percent of the width
        public int moveY;         // percent of the height
    }

    public static final int[] COLORS = {0xFFFFFF, 0xE11D48, 0xFFD166, 0x4ADE80, 0x60A5FA, 0xC084FC, 0xFB923C,
            0x101010};
    public static final String[] COLOR_NAMES = {"White", "Red", "Yellow", "Green", "Blue", "Purple", "Orange",
            "Black"};
    public static final String[] FONTS = {"Shadow", "Plain", "Box", "Outline"};
    public static final String[] ANIMATIONS = {"None", "Fade", "Typing", "Pop", "Slide up"};

    public static final class Sound {
        public String file;
        public double at;
        public int volume = 100;

        public Sound() {}

        public Sound(String file, double at) {
            this.file = file;
            this.at = at;
        }
    }

    public String name = "My Edit";
    public List<Segment> segments = new ArrayList<>();
    public List<Title> titles = new ArrayList<>();
    public List<Sound> sounds = new ArrayList<>();
    public List<Double> chapters = new ArrayList<>();
    public String music = "";
    public int musicVolume = 100;
    public boolean musicFade;
    public String picture = "";
    public int pictureSize = 16;   // percent of the width
    public int pictureSpot = 2;    // 0..8, left to right, top to bottom
    public int aspect;             // index into ASPECTS
    public boolean fill = true;    // crop to fill the new shape instead of adding bars
    public int height = 0;         // 0 keeps the recorded size
    public int fps = 30;
    public int quality = 1;        // 0 small file, 1 good, 2 best

    public double duration() {
        double total = 0;
        for (Segment s : segments) total += s.length();
        return total;
    }

    /** Width and height of the finished video, for a recording of this size. */
    public int[] size(int recordedWidth, int recordedHeight) {
        double ratio = aspect == 0 ? recordedWidth / (double) recordedHeight : RATIOS[aspect % RATIOS.length];
        int h = height != 0 ? height : recordedHeight;
        int w = (int) Math.round(h * ratio);
        return new int[]{Math.max(16, w & ~3), Math.max(16, h & ~3)};
    }

    /** Index of the part playing at this timeline time. */
    public int indexAt(double time) {
        double start = 0;
        for (int i = 0; i < segments.size(); i++) {
            start += segments.get(i).length();
            if (time < start) return i;
        }
        return segments.size() - 1;
    }

    public double startOf(int index) {
        double start = 0;
        for (int i = 0; i < index; i++) start += segments.get(i).length();
        return start;
    }

    public double sourceTime(int index, double time) {
        Segment s = segments.get(index);
        if (s.freeze) return s.in;
        double passed = (time - startOf(index)) * s.speed;
        double at = s.reverse ? s.out - passed - 0.001 : s.in + passed;
        return Math.max(s.in, Math.min(s.out, at));
    }

    /** Cuts the part at this time into two. */
    public boolean split(double time) {
        if (segments.isEmpty()) return false;
        int i = indexAt(time);
        Segment s = segments.get(i);
        double passed = (time - startOf(i)) * s.speed;
        double length = s.out - s.in;
        if (passed < 0.1 || length - passed < 0.1) return false;
        Segment second = s.copy();
        if (s.freeze) {
            s.out = s.in + passed;
            second.out = second.in + (length - passed);
        } else if (s.reverse) {
            double at = s.out - passed;
            second.out = at;
            s.in = at;
        } else {
            second.in = s.in + passed;
            s.out = s.in + passed;
        }
        segments.add(i + 1, second);
        return true;
    }

    /** Holds the picture at this time still for some seconds. */
    public void freezeAt(double time, double seconds) {
        int i = indexAt(time);
        double at = sourceTime(i, time);
        Segment still = segments.get(i).copy();
        still.freeze = true;
        still.reverse = false;
        still.speed = 1;
        still.transition = 0;
        still.in = at;
        still.out = at + seconds;
        if (split(time)) segments.add(i + 1, still);
        else segments.add(time - startOf(i) < segments.get(i).length() / 2 ? i : i + 1, still);
    }

    /** Removes the part between two timeline times. */
    public boolean cut(double from, double to) {
        if (to - from < 0.1 || (from < 0.1 && to > duration() - 0.1)) return false;
        split(from);
        split(to);
        double start = 0;
        List<Segment> keep = new ArrayList<>();
        for (Segment s : segments) {
            double middle = start + s.length() / 2;
            if (middle < from || middle > to) keep.add(s);
            start += s.length();
        }
        if (keep.isEmpty()) return false;
        segments = keep;
        return true;
    }
}
