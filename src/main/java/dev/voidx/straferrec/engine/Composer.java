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
        boolean plain = s.look == 0 && s.shader == 0 && s.blur == 0 && s.opacity >= 100 && s.transition == 0
                && project.picture.isEmpty() && titlesAt(time).length == 0 && r.width == width && r.height == height;
        if (!plain) return null;
        hasPrevious = false;
        return r.jpeg(r.picture((int) (project.sourceTime(i, time) * r.fps)));
    }

    public int[] frame(double time) throws IOException {
        int i = project.indexAt(time);
        Project.Segment s = project.segments.get(i);
        Avi.Reader r = reader(s.file);
        int index = r.picture((int) (project.sourceTime(i, time) * r.fps));
        if (r != lastReader || index != lastPicture) {
            cached = jpeg.decode(r.jpeg(index), cached);
            lastReader = r;
            lastPicture = index;
        }
        fit(cached);
        effects.look(out, s.look);
        effects.shader(out, s.shader);
        if (s.blur > 0) {
            if (hasPrevious) effects.trail(out, previous, s.blur);
            System.arraycopy(out, 0, previous, 0, out.length);
            hasPrevious = true;
        } else {
            hasPrevious = false;
        }
        double fade = 1;
        if (s.transition == 1) {
            double into = time - project.startOf(i);
            fade = Math.max(0, Math.min(1, Math.min(into, s.length() - into) / 0.4));
        }
        effects.dim(out, (int) (256 * fade * s.opacity / 100.0));
        for (Project.Title t : titlesAt(time)) {
            effects.text(out, font, t.text, t.size, t.position, Project.COLORS[t.color], t.font);
        }
        if (!project.picture.isEmpty()) {
            if (!logoTried) {
                logoTried = true;
                try {
                    logo = jpeg.decode(Files.readAllBytes(Path.of(project.picture)));
                } catch (IOException e) {
                    StraferRecClient.LOG.warn("Logo could not be read", e);
                }
            }
            if (logo != null) effects.logo(out, logo.pixels, logo.width, logo.height);
        }
        return out;
    }

    /** Scales into the output, with black bars when the shape differs. */
    private void fit(Jpeg.Picture p) {
        if (p.width == width && p.height == height) {
            System.arraycopy(p.pixels, 0, out, 0, out.length);
            return;
        }
        int w = Math.min(width, p.width * height / p.height);
        int h = Math.min(height, p.height * width / p.width);
        int left = (width - w) / 2;
        int top = (height - h) / 2;
        java.util.Arrays.fill(out, 0xFF000000);
        for (int y = 0; y < h; y++) {
            int row = y * p.height / h * p.width;
            for (int x = 0; x < w; x++) out[(top + y) * width + left + x] = p.pixels[row + x * p.width / w];
        }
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
