package dev.voidx.straferrec.media;

import java.util.ArrayList;
import java.util.List;

/** An edit: video segments plus text, sounds, music and a picture. Plain Java. */
public final class Project {
    public static final String[] LOOKS = {"None", "Cinematic", "Vivid", "Warm", "Cold", "B&W", "Sepia"};
    public static final String[] SHADERS = {"Off", "Bloom", "Dreamy", "Vignette", "Sharp", "Night", "Golden"};
    public static final String[] TRANSITIONS = {"None", "Fade"};
    public static final double[] SPEEDS = {0.25, 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4};

    public static final class Segment {
        public String file;
        public double in;
        public double out;
        public double speed = 1;
        public int look;
        public int shader;
        public int transition;
        public int blur;
        public int volume = 100;
        public int opacity = 100;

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
            s.transition = transition;
            s.blur = blur;
            s.volume = volume;
            s.opacity = opacity;
            return s;
        }
    }

    public static final class Title {
        public String text = "Text";
        public double start;
        public double end;
        public int size = 2;      // 1 small, 2 medium, 3 large
        public int position = 2;  // 0 top, 1 middle, 2 bottom
        public int color;         // index into COLORS
        public int font;          // index into FONTS
    }

    public static final int[] COLORS = {0xFFFFFF, 0xE11D48, 0xFFD166, 0x4ADE80, 0x60A5FA};

    public static final String[] FONTS = {"Clean", "Classic", "Code"};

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
    public String music = "";
    public int musicVolume = 100;
    public String picture = "";
    public int height = 1080;  // 0 keeps the recorded size
    public int fps = 60;
    public int quality = 1;    // 0 small file, 1 good, 2 best

    public double duration() {
        double total = 0;
        for (Segment s : segments) total += s.length();
        return total;
    }

    /** Index of the segment playing at this timeline time. */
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
        return Math.max(s.in, Math.min(s.out, s.in + (time - startOf(index)) * s.speed));
    }

    /** Cuts the segment at this time into two. */
    public boolean split(double time) {
        if (segments.isEmpty()) return false;
        int i = indexAt(time);
        Segment s = segments.get(i);
        double at = sourceTime(i, time);
        if (at - s.in < 0.1 || s.out - at < 0.1) return false;
        Segment second = s.copy();
        second.in = at;
        s.out = at;
        segments.add(i + 1, second);
        return true;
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
