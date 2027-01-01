package dev.voidx.straferrec.engine;

import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.media.Project;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Builds the picture of an edit at any time. The editor preview and the export use this
 * same code, so what you see is what you get. Use from one thread.
 */
public final class Composer implements AutoCloseable {
    private final Project project;
    public final int width;
    public final int height;
    private final Effects effects;
    private final Effects.Font font;
    private final Jpeg jpeg = new Jpeg();
    private final Map<String, Avi.Reader> readers = new HashMap<>();
    private Jpeg.Picture logo;
    private boolean logoTried;
    private final int[] out;
    private final int[] previous;
    private boolean hasPrevious;
    private Avi.Reader lastReader;
    private int lastPicture = -1;
    private Jpeg.Picture cached;
    private int[] otherOut;
    private String otherKey = "";

    public Composer(Project project, int width, int height, Effects.Font font) {
        this.project = project;
        this.width = width;
        this.height = height;
        this.font = font;
        this.effects = new Effects(width, height);
        this.out = new int[width * height];
        this.previous = new int[width * height];
    }

    /** Call on the game thread: reads the game's letter sheet. */
    public static Effects.Font gameFont() {
        Identifier id = Identifier.withDefaultNamespace("textures/font/ascii.png");
        try (InputStream in = Minecraft.getInstance().getResourceManager().open(id); Jpeg decoder = new Jpeg()) {
            Jpeg.Picture sheet = decoder.decode(in.readAllBytes());
            return new Effects.Font(sheet.pixels, sheet.width);
        } catch (IOException e) {
            StraferRecClient.LOG.error("Font not available", e);
            return new Effects.Font(new int[128 * 128], 128);
        }
    }

    private Avi.Reader reader(String file) throws IOException {
        Avi.Reader r = readers.get(file);
        if (r == null) readers.put(file, r = new Avi.Reader(Path.of(file)));
        return r;
    }

    private Project.Title[] titlesAt(double time) {
        return project.titles.stream().filter(t -> !t.text.isBlank() && time >= t.start && time <= t.end)
                .toArray(Project.Title[]::new);
    }

    /** The stored JPEG when this moment needs no drawing at all, else null. */
    public byte[] untouched(double time) throws IOException {
        int i = project.indexAt(time);
        Project.Segment s = project.segments.get(i);
        Avi.Reader r = reader(s.file);
        boolean plain = s.plain() && project.picture.isEmpty() && titlesAt(time).length == 0
                && r.width == width && r.height == height;
        if (!plain) return null;
        hasPrevious = false;
        return r.jpeg(r.picture((int) (project.sourceTime(i, time) * r.fps)));
    }

    public int[] frame(double time) throws IOException {
        int i = project.indexAt(time);
        Project.Segment s = project.segments.get(i);
        double into = time - project.startOf(i);
        double length = 0.6;
        double progress = s.transition == 0 ? 1 : Math.max(0, Math.min(1, into / Math.min(length, s.length())));
        int[] last = null;
        if (s.transition == 6 && progress < 1 && i > 0) {
            last = other(i - 1, Math.max(0, project.startOf(i) - 0.04));
        }
        Avi.Reader r = reader(s.file);
        int index = r.picture((int) (project.sourceTime(i, time) * r.fps));
        if (r != lastReader || index != lastPicture) {
            cached = jpeg.decode(r.jpeg(index), cached);
            lastReader = r;
            lastPicture = index;
        }
        double zoom = s.transition == 3 ? 1 + (1 - progress) * 0.8 : 1;
        int slide = s.transition == 4 ? (int) ((1 - progress) * width) : 0;
        place(cached, s, out, zoom, slide);
        int frame = (int) (time * 30);
        effects.look(out, s.look);
        effects.adjust(out, s.brightness, s.contrast, s.saturation, s.warmth);
        effects.shader(out, s.shader);
        effects.effect(out, s.effect, s.strength, frame);
        if (s.blur > 0) {
            if (hasPrevious) effects.trail(out, previous, s.blur);
            System.arraycopy(out, 0, previous, 0, out.length);
            hasPrevious = true;
        } else {
            hasPrevious = false;
        }
        double fade = 1;
        if (s.transition == 1) {
            // Fades in at the start of the part and out at its end.
            fade = Math.max(0, Math.min(1, Math.min(into, s.length() - into) / 0.4));
        } else if (progress < 1) {
            if (s.transition == 2) effects.adjust(out, (int) (100 * (1 - progress)), (int) (-100 * (1 - progress)), 0, 0);
            if (s.transition == 5) {
                for (int y = 0; y < height; y++) {
                    Arrays.fill(out, y * width + (int) (width * progress), (y + 1) * width, 0xFF000000);
                }
            }
            if (s.transition == 6 && last != null) effects.mix(out, last, (int) (256 * (1 - progress)));
            if (s.transition == 7) effects.soften(out, (int) ((1 - progress) * height / 20));
        }
        effects.dim(out, (int) (256 * fade * s.opacity / 100.0));
        for (Project.Title t : titlesAt(time)) title(t, time);
        if (!project.picture.isEmpty()) {
            if (!logoTried) {
                logoTried = true;
                try {
                    logo = jpeg.decode(Files.readAllBytes(Path.of(project.picture)));
                } catch (IOException e) {
                    StraferRecClient.LOG.warn("Logo could not be read", e);
                }
            }
            if (logo != null) {
                effects.logo(out, logo.pixels, logo.width, logo.height, project.pictureSize, project.pictureSpot);
            }
        }
        return out;
    }

    private void title(Project.Title t, double time) {
        double in = Math.max(0, Math.min(1, (time - t.start) / 0.4));
        double left = Math.max(0, Math.min(1, (t.end - time) / 0.4));
        String text = t.text;
        int alpha = 256;
        double grow = 1;
        int shift = 0;
        switch (t.animation) {
            case 1 -> alpha = (int) (256 * Math.min(in, left));
            case 2 -> text = text.substring(0, Math.max(0, Math.min(text.length(),
                    (int) Math.ceil((time - t.start) * 14))));
            case 3 -> {
                double x = Math.max(0, Math.min(1, (time - t.start) / 0.3));
                grow = x < 1 ? 0.4 + 0.9 * x - 0.3 * x * x : 1;
            }
            case 4 -> {
                shift = (int) ((1 - in) * height / 5);
                alpha = (int) (256 * Math.min(1, in * 2));
            }
            default -> { }
        }
        effects.text(out, font, text, t.size, t.position, Project.COLORS[t.color % Project.COLORS.length], t.font,
                t.moveX * width / 100, t.moveY * height / 100 + shift, grow, alpha);
    }

    /** The last picture of another part, for a dissolve. */
    private int[] other(int index, double time) throws IOException {
        Project.Segment s = project.segments.get(index);
        Avi.Reader r = reader(s.file);
        int picture = r.picture((int) (project.sourceTime(index, time) * r.fps));
        String key = s.file + "#" + picture;
        if (!key.equals(otherKey)) {
            Jpeg.Picture p = jpeg.decode(r.jpeg(picture));
            if (otherOut == null) otherOut = new int[width * height];
            place(p, s, otherOut, 1, 0);
            effects.look(otherOut, s.look);
            effects.adjust(otherOut, s.brightness, s.contrast, s.saturation, s.warmth);
            effects.shader(otherOut, s.shader);
            otherKey = key;
        }
        return otherOut;
    }

    /**
     * Draws the recorded picture into the output: turned, mirrored, zoomed and moved, filling
     * the output shape or leaving black bars.
     */
    private void place(Jpeg.Picture p, Project.Segment s, int[] to, double extraZoom, int slide) {
        boolean turned = (s.rotate & 1) == 1;
        double w = turned ? p.height : p.width;
        double h = turned ? p.width : p.height;
        boolean fill = project.aspect != 0 && project.fill;
        double scale = (fill ? Math.max(width / w, height / h) : Math.min(width / w, height / h))
                * s.zoom / 100.0 * extraZoom;
        double pw = w * scale;
        double ph = h * scale;
        if (s.rotate == 0 && !s.flipH && !s.flipV && slide == 0 && p.width == width && p.height == height
                && Math.abs(scale - 1) < 0.001) {
            System.arraycopy(p.pixels, 0, to, 0, to.length);
            return;
        }
        double left = (width - pw) / 2 + s.panX / 100.0 * Math.abs(pw - width) / 2 + slide;
        double top = (height - ph) / 2 + s.panY / 100.0 * Math.abs(ph - height) / 2;
        int r = s.rotate & 3;
        int[] across = new int[width];
        for (int x = 0; x < width; x++) {
            double u = (x + 0.5 - left) / pw;
            if (u < 0 || u >= 1) {
                across[x] = -1;
                continue;
            }
            if (s.flipH) u = 1 - u;
            across[x] = switch (r) {
                case 1 -> clip((1 - u) * p.height, p.height) * p.width;
                case 2 -> clip((1 - u) * p.width, p.width);
                case 3 -> clip(u * p.height, p.height) * p.width;
                default -> clip(u * p.width, p.width);
            };
        }
        for (int y = 0; y < height; y++) {
            double v = (y + 0.5 - top) / ph;
            int row = y * width;
            if (v < 0 || v >= 1) {
                Arrays.fill(to, row, row + width, 0xFF000000);
                continue;
            }
            if (s.flipV) v = 1 - v;
            int down = switch (r) {
                case 1 -> clip(v * p.width, p.width);
                case 2 -> clip((1 - v) * p.height, p.height) * p.width;
                case 3 -> clip((1 - v) * p.width, p.width);
                default -> clip(v * p.height, p.height) * p.width;
            };
            for (int x = 0; x < width; x++) to[row + x] = across[x] < 0 ? 0xFF000000 : p.pixels[across[x] + down];
        }
    }

    private static int clip(double v, int size) {
        return Math.max(0, Math.min(size - 1, (int) v));
    }

    @Override
    public void close() {
        jpeg.close();
        for (Avi.Reader r : readers.values()) {
            try {
                r.close();
            } catch (IOException e) {
                StraferRecClient.LOG.warn("Could not close video", e);
            }
        }
        readers.clear();
    }
}
