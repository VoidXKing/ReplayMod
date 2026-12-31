package dev.voidx.straferrec.gui;

import com.google.gson.Gson;
import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Composer;
import dev.voidx.straferrec.engine.Export;
import dev.voidx.straferrec.engine.Sounds;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.media.Ffmpeg;
import dev.voidx.straferrec.media.Project;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** The video editor. */
final class EditorScreen extends BaseScreen {
    private static final Gson GSON = new Gson();
    private static final String[] TABS = {"Clip", "Text", "SFX", "Out"};
    private static volatile String job = "";
    private static volatile boolean busy;

    private final Library.Clip clip;
    private final VideoSurface video = new VideoSurface();
    private final Deque<String> undo = new ArrayDeque<>();
    private final Deque<String> redo = new ArrayDeque<>();
    Project project;
    double position;
    double zoom = 1;
    double cutFrom = -1;
    int title = -1;
    private int tab;
    private Project.Segment copied;
    private boolean playing;
    private long startedAt;
    private double startedFrom;
    private Effects.Font letterSheet;
    private String note = "Ready";
    private AudioPlayer sound;
    private volatile String previewKey = "";
    private volatile boolean previewReady;
    private volatile boolean previewBuilding;
    private boolean previewSilent;
    private int selected;
    private static final Path PREVIEW = Library.WORK.resolve("preview.wav");

    EditorScreen(Screen parent, Library.Clip clip) {
        super("Editor", parent);
        this.clip = clip;
        project = Library.project(clip);
    }

    @Override
    protected void init() {
        if (letterSheet == null) letterSheet = Composer.gameFont();
        // Top bar
        int x = 84;
        button(x, 4, 28, 18, "REC", () -> {
            StraferRecClient.recorder.start();
            if (minecraft.level != null) minecraft.setScreen(null);
        });
        button(x + 30, 4, 34, 18, () -> playing ? "Pause" : "Play", this::toggle);
        button(x + 66, 4, 28, 18, "Stop", () -> seek(0));
        button(x + 96, 4, 28, 18, "Shot", this::screenshot);
        button(x + 130, 4, 30, 18, "Undo", () -> history(undo, redo));
        button(x + 162, 4, 30, 18, "Redo", () -> history(redo, undo));
        button(width - 118, 4, 30, 18, "Save", this::save);
        button(width - 86, 4, 40, 18, "Export", this::export).selected(() -> true);
        button(width - 44, 4, 12, 18, "?", () -> minecraft.setScreen(new HelpScreen(this)));
        button(width - 30, 4, 12, 18, "S", () -> minecraft.setScreen(new SettingsScreen(this)));
        button(width - 16, 4, 12, 18, "X", this::onClose);

        if (width >= 520) {
            EditBox name = new EditBox(font, x + 198, 5, width - 118 - (x + 198) - 8, 16, Component.literal("Project name"));
            name.setMaxLength(60);
            name.setValue(project.name);
            name.setResponder(v -> project.name = v);
            addRenderableWidget(name);
        }

        // Tools
        String[] names = {"Cut", "Copy", "Paste", "Delete", "Split", "Merge", "Speed", "Volume", "Text", "Filter", "Trans", "Effect", "Logo", "Shader"};
        Runnable[] actions = {
                this::cut,
                () -> {
                    copied = segment().copy();
                    note = "Part copied";
                },
                () -> {
                    if (copied == null) note = "Copy a part first";
                    else edit(() -> project.segments.add(project.indexAt(position) + 1, copied.copy()));
                },
                () -> {
                    if (project.segments.size() < 2) note = "Split first, then delete a part";
                    else edit(() -> project.segments.remove(project.indexAt(position)));
                },
                () -> edit(() -> note = project.split(position) ? "Split" : "Move away from the edge first"),
                this::merge,
                () -> edit(() -> segment().speed = next(Project.SPEEDS, segment().speed)),
                () -> edit(() -> segment().volume = segment().volume >= 200 ? 0 : segment().volume + 25),
                this::addText,
                () -> edit(() -> segment().look = (segment().look + 1) % Project.LOOKS.length),
                () -> edit(() -> segment().transition = (segment().transition + 1) % Project.TRANSITIONS.length),
                () -> edit(() -> segment().blur = (segment().blur + 1) % 4),
                this::picture,
                () -> edit(() -> segment().shader = (segment().shader + 1) % Project.SHADERS.length),
        };
        for (int i = 0; i < names.length; i++) {
            button(3 + (i % 2) * 39, 26 + (i / 2) * 17, 38, 15, names[i], actions[i]);
        }

        // Properties
        int px = width - 108;
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            button(px + i * 26, 26, 25, 14, TABS[i], () -> {
                tab = index;
                rebuildWidgets();
            }).selected(() -> tab == index);
        }
        properties(px);

        addRenderableWidget(new Timeline(this, 4, height - 72, width - 8));
        int by = height - 16;
        button(width - 204, by, 38, 14, "+BGM", () -> pickSound(true));
        button(width - 164, by, 38, 14, "+SFX", () -> pickSound(false));
        button(width - 124, by, 40, 14, "No snd", () -> edit(() -> {
            project.music = "";
            project.sounds.clear();
        }));
        button(width - 80, by, 24, 14, "Z+", () -> zoom = Math.min(16, zoom * 2));
        button(width - 54, by, 24, 14, "Z-", () -> zoom = Math.max(1, zoom / 2));
        button(width - 28, by, 24, 14, "Fit", () -> zoom = 1);
        show();
    }

    private void properties(int px) {
        if (tab == 0) {
            row(px, 0, () -> "Speed " + segment().speed + "x", () -> segment().speed = next(Project.SPEEDS, segment().speed));
            row(px, 1, () -> "Volume " + segment().volume + "%",
                    () -> segment().volume = segment().volume >= 200 ? 0 : segment().volume + 25);
            row(px, 2, () -> "Opacity " + segment().opacity + "%",
                    () -> segment().opacity = segment().opacity <= 25 ? 100 : segment().opacity - 25);
            row(px, 3, () -> "Filter " + Project.LOOKS[segment().look % Project.LOOKS.length],
                    () -> segment().look = (segment().look + 1) % Project.LOOKS.length);
            row(px, 4, () -> "Shader " + Project.SHADERS[segment().shader % Project.SHADERS.length],
                    () -> segment().shader = (segment().shader + 1) % Project.SHADERS.length);
            row(px, 5, () -> "Fade " + (segment().transition == 0 ? "off" : "on"),
                    () -> segment().transition = 1 - segment().transition);
            row(px, 6, () -> "Motion blur " + segment().blur, () -> segment().blur = (segment().blur + 1) % 4);
        } else if (tab == 2) {
            soundRows(px);
        } else if (tab == 1) {
            if (title < 0 || title >= project.titles.size()) {
                button(px, 44, 104, 15, "Add text", this::addText);
                return;
            }
            Project.Title t = project.titles.get(title);
            EditBox box = new EditBox(font, px + 1, 44, 102, 15, Component.literal("Text"));
            box.setMaxLength(60);
            box.setValue(t.text);
            box.setResponder(v -> {
                project.titles.get(Math.min(title, project.titles.size() - 1)).text = v;
                show();
            });
            addRenderableWidget(box);
            row(px, 1, () -> "Size " + new String[]{"", "S", "M", "L"}[t.size], () -> t.size = t.size % 3 + 1);
            row(px, 2, () -> new String[]{"Top", "Middle", "Bottom"}[t.position], () -> t.position = (t.position + 1) % 3);
            row(px, 3, () -> "Colour " + (t.color + 1), () -> t.color = (t.color + 1) % Project.COLORS.length);
            row(px, 4, () -> "Starts here", () -> t.start = Math.min(position, t.end - 0.2));
            row(px, 5, () -> "Ends here", () -> t.end = Math.max(position, t.start + 0.2));
            row(px, 6, () -> "Font " + Project.FONTS[t.font], () -> t.font = (t.font + 1) % Project.FONTS.length);
            button(px, 44 + 7 * rowStep(), 104, rowStep() - 2, "Remove text", () -> edit(() -> {
                project.titles.remove(t);
                title = project.titles.size() - 1;
            }));
        } else {
            row(px, 0, () -> "Size " + (project.height == 0 ? "original" : project.height + "p"),
                    () -> project.height = project.height == 0 ? 360 : project.height == 360 ? 480 : project.height == 480 ? 720 : 0);
            row(px, 1, () -> project.fps + " FPS", () -> project.fps = project.fps == 30 ? 20 : 30);
            row(px, 2, () -> new String[]{"Small file", "Good quality", "Best quality"}[project.quality],
                    () -> project.quality = (project.quality + 1) % 3);
            row(px, 4, () -> project.picture.isEmpty() ? "No logo" : "Remove logo", () -> project.picture = "");
            EditBox box = new EditBox(font, px + 1, 95, 102, 15, Component.literal("Name"));
            box.setMaxLength(60);
            box.setValue(project.name);
            box.setResponder(v -> project.name = v);
            addRenderableWidget(box);
        }
    }

    /** Keeps all eight property rows above the timeline on small windows. */
    private int rowStep() {
        return Math.min(17, (height - 118) / 8);
    }

    private void soundRows(int px) {
        selected = Math.max(0, Math.min(selected, project.sounds.size() - 1));
        button(px, 44, 104, rowStep() - 2, "Add SFX", () -> pickSound(false));
        if (!project.sounds.isEmpty()) {
            Project.Sound s = project.sounds.get(selected);
            row(px, 1, () -> "SFX " + (selected + 1) + "/" + project.sounds.size(),
                    () -> selected = (selected + 1) % project.sounds.size());
            row(px, 2, () -> "Move to line", () -> s.at = position);
            row(px, 3, () -> "SFX vol " + s.volume + "%", () -> s.volume = s.volume >= 200 ? 25 : s.volume + 25);
            row(px, 4, () -> "Remove SFX", () -> project.sounds.remove(s));
        }
        button(px, 44 + 5 * rowStep(), 104, rowStep() - 2, "Add music", () -> pickSound(true));
        if (!project.music.isEmpty()) {
            row(px, 6, () -> "Music vol " + project.musicVolume + "%",
                    () -> project.musicVolume = project.musicVolume >= 200 ? 0 : project.musicVolume + 25);
            row(px, 7, () -> "Remove music", () -> project.music = "");
        }
    }

    private void row(int x, int index, java.util.function.Supplier<String> label, Runnable change) {
        button(x, 44 + index * rowStep(), 104, rowStep() - 2, label, () -> edit(change));
    }

    private static double next(double[] values, double now) {
        for (double v : values) if (v > now + 0.001) return v;
        return values[0];
    }

    private Project.Segment segment() {
        return project.segments.get(project.indexAt(position));
    }

    /** Every change goes through here so it can be undone. */
    private void edit(Runnable change) {
        stopSound();
        undo.push(GSON.toJson(project));
        if (undo.size() > 50) undo.removeLast();
        redo.clear();
        playing = false;
        change.run();
        position = Math.min(position, project.duration());
        autoSave();
        rebuildWidgets();
    }

    private void history(Deque<String> from, Deque<String> to) {
        if (from.isEmpty()) {
            note = "Nothing to undo or redo";
            return;
        }
        playing = false;
        to.push(GSON.toJson(project));
        project = GSON.fromJson(from.pop(), Project.class);
        position = Math.min(position, project.duration());
        autoSave();
        rebuildWidgets();
    }

    private void cut() {
        if (cutFrom < 0) {
            cutFrom = position;
            note = "Now move to the end and press Cut again";
            return;
        }
        double a = Math.min(cutFrom, position);
        double b = Math.max(cutFrom, position);
        cutFrom = -1;
        edit(() -> {
            note = project.cut(a, b) ? "Cut" : "Selection is too small or is the whole video";
            position = a;
        });
    }

    private void addText() {
        edit(() -> {
            Project.Title t = new Project.Title();
            t.start = Math.max(0, Math.min(position, project.duration() - 0.5));
            t.end = Math.min(project.duration(), t.start + 3);
            project.titles.add(t);
            title = project.titles.size() - 1;
            tab = 1;
        });
    }

    private void merge() {
        playing = false;
        minecraft.setScreen(new PickerScreen(this, "Add a video", () -> Library.list().stream().filter(c -> !c.trashed && "avi".equals(c.ext))
                .map(c -> new PickerScreen.Item(ViewerScreen.name(c), c.id)).collect(Collectors.toList()),
                item -> Library.list().stream().filter(c -> c.id.equals(item.path)).findFirst().ifPresent(c -> {
                    undo.push(GSON.toJson(project));
                    redo.clear();
                    project.segments.add(new Project.Segment(c.video().toString(), 0, c.seconds));
                })));
    }

    private void picture() {
        pick("Choose a logo (PNG or JPG)", new String[]{".png", ".jpg", ".jpeg"}, path -> project.picture = path);
    }

    /** Sounds that come with the game, offered next to the user's own files. */
    private static final String[][] GAME_MUSIC = {{"Mall disc", "records/mall"}, {"Wait disc", "records/wait"},
            {"Cat disc", "records/cat"}, {"Pigstep disc", "records/pigstep"}, {"Otherside disc", "records/otherside"}};
    private static final String[][] GAME_SFX = {{"Level up", "random/levelup"}, {"XP orb", "random/orb"},
            {"Explosion", "random/explode1"}, {"Click", "random/click"}, {"Bow", "random/bow"},
            {"Anvil", "random/anvil_land"}, {"Thunder", "ambient/weather/thunder1"},
            {"Firework", "fireworks/launch1"}, {"Dragon", "mob/enderdragon/growl1"}, {"Glass", "random/glass1"}};

    private void pickSound(boolean music) {
        double at = position;
        playing = false;
        stopSound();
        minecraft.setScreen(new PickerScreen(this, music ? "Choose music" : "Choose a sound effect", () -> {
            List<PickerScreen.Item> items = new ArrayList<>();
            for (Path p : Library.media(".ogg", ".wav")) {
                items.add(new PickerScreen.Item(p.getFileName().toString(), p.toString()));
            }
            for (String[] sound : music ? GAME_MUSIC : GAME_SFX) {
                Identifier id = Identifier.withDefaultNamespace("sounds/" + sound[1] + ".ogg");
                if (minecraft.getResourceManager().getResource(id).isPresent()) {
                    items.add(new PickerScreen.Item("Game: " + sound[0], "game:" + sound[1]));
                }
            }
            return items;
        }, item -> {
            String path = item.path.startsWith("game:") ? extract(item.path.substring(5)) : item.path;
            if (path == null) return;
            undo.push(GSON.toJson(project));
            redo.clear();
            if (music) {
                project.music = path;
            } else {
                project.sounds.add(new Project.Sound(path, at));
                selected = project.sounds.size() - 1;
            }
            tab = 2;
            autoSave();
        }));
    }

    private String extract(String name) {
        Path file = Library.MEDIA.resolve("game").resolve(name.replace('/', '_') + ".ogg");
        try {
            Files.createDirectories(file.getParent());
            if (!Files.exists(file)) {
                try (InputStream in = minecraft.getResourceManager()
                        .open(Identifier.withDefaultNamespace("sounds/" + name + ".ogg"))) {
                    Files.copy(in, file);
                }
            }
            return file.toString();
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not copy game sound", e);
            return null;
        }
    }

    /** Mixes the edit's sound in the background, then plays it along with the picture. */
    private void updateSound() {
        if (!playing) {
            stopSound();
            return;
        }
        if (sound != null) {
            sound.update(1);
            return;
        }
        String key = Integer.toString(GSON.toJson(project).hashCode());
        if (previewReady && key.equals(previewKey)) {
            if (!previewSilent) sound = AudioPlayer.wav(PREVIEW, position);
            return;
        }
        if (previewBuilding) return;
        previewBuilding = true;
        previewReady = false;
        Project copy = copy();
        Thread thread = new Thread(() -> {
            try {
                Library.folders();
                previewSilent = !Sounds.mix(copy, PREVIEW);
            } catch (IOException | RuntimeException e) {
                StraferRecClient.LOG.warn("Preview sound failed", e);
                previewSilent = true;
            }
            previewKey = key;
            previewReady = true;
            previewBuilding = false;
        }, "strafer-rec-preview");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        thread.start();
    }

    private void stopSound() {
        if (sound != null) sound.close();
        sound = null;
    }

    private void pick(String heading, String[] endings, java.util.function.Consumer<String> use) {
        playing = false;
        minecraft.setScreen(new PickerScreen(this, heading, () -> {
            List<Path> files = Library.media(endings);
            return files.stream().map(p -> new PickerScreen.Item(p.getFileName().toString(), p.toString()))
                    .collect(Collectors.toList());
        }, item -> {
            undo.push(GSON.toJson(project));
            redo.clear();
            use.accept(item.path);
        }));
    }

    private Project copy() {
        return GSON.fromJson(GSON.toJson(project), Project.class);
    }

    /** Sets up the preview again after the edit changed. */
    private void show() {
        if (project.segments.isEmpty()) return;
        video.edit(copy(), clip.width, clip.height, letterSheet);
        video.show(position);
    }

    void seek(double to) {
        playing = false;
        stopSound();
        position = Math.max(0, Math.min(project.duration(), to));
    }

    private void toggle() {
        if (playing) {
            playing = false;
            stopSound();
            return;
        }
        if (position >= project.duration() - 0.1) position = 0;
        startedFrom = position;
        startedAt = System.nanoTime();
        playing = true;
    }

    private void advance() {
        if (!playing) return;
        position = startedFrom + (System.nanoTime() - startedAt) / 1e9;
        if (position >= project.duration()) {
            position = project.duration();
            playing = false;
        }
    }

    private void autoSave() {
        try {
            Files.writeString(clip.project(), GSON.toJson(project));
        } catch (IOException e) {
            StraferRecClient.LOG.warn("Auto save failed", e);
        }
    }

    private void save() {
        try {
            Files.writeString(clip.project(), GSON.toJson(project));
            note = "Project saved";
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not save project", e);
            note = "Could not save project";
        }
    }

    private void screenshot() {
        Project copy = copy();
        double time = position;
        Effects.Font letters = letterSheet;
        int w = clip.width;
        int h = clip.height;
        new Thread(() -> {
            try (Composer composer = new Composer(copy, w, h, letters); NativeImage image = new NativeImage(w, h, false)) {
                int[] pixels = composer.frame(time);
                MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
                Library.folders();
                image.writeToFile(Library.SHOTS.resolve(Library.newId() + ".png"));
                job = "Screenshot saved";
            } catch (IOException ex) {
                StraferRecClient.LOG.error("Screenshot failed", ex);
                job = "Screenshot failed";
            }
        }, "strafer-rec-shot").start();
    }

    private void export() {
        if (busy) return;
        save();
        busy = true;
        job = "Exporting video...";
        Project copy = copy();
        Effects.Font letters = letterSheet;
        Library.Clip out = new Library.Clip();
        out.id = Library.newId();
        out.ext = "avi";
        out.name = copy.name;
        out.created = System.currentTimeMillis();
        out.height = copy.height == 0 ? clip.height : copy.height;
        out.width = copy.height == 0 ? clip.width : (clip.width * copy.height / clip.height) & ~3;
        out.seconds = Math.max(1, Math.round(copy.duration() * copy.fps)) / (double) copy.fps;
        String ffmpeg = StraferRecClient.settings.ffmpegPath;
        Thread thread = new Thread(() -> {
            try {
                Export.run(copy, out.width, out.height, letters, Library.WORK, out.video(),
                        percent -> job = "Exporting video... " + percent + "%");
                thumbnail(copy, letters, out);
                Library.save(out);
                job = "Export finished. It is in your video list.";
                // A computer that already has FFmpeg also gets an MP4 to share.
                String tool = Ffmpeg.locate(ffmpeg);
                if (tool != null) {
                    Path folder = Library.ROOT.resolve("exports");
                    Files.createDirectories(folder);
                    Ffmpeg.toMp4(tool, out.video(), folder.resolve(out.id + ".mp4"), Library.WORK.resolve("mp4.log"));
                    job = "Export finished (MP4 copy in exports folder)";
                }
            } catch (IOException | RuntimeException ex) {
                StraferRecClient.LOG.error("Export failed", ex);
                job = "Export failed: " + ex.getMessage();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                busy = false;
            }
        }, "strafer-rec-export");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        thread.start();
    }

    private static void thumbnail(Project p, Effects.Font letters, Library.Clip out) throws IOException {
        try (Composer composer = new Composer(p, 192, 108, letters); NativeImage image = new NativeImage(192, 108, false)) {
            int[] pixels = composer.frame(out.seconds / 3);
            MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
            image.writeToFile(out.thumb());
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (getFocused() instanceof EditBox) return super.keyPressed(event);
        boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
        int key = event.key();
        if (key == GLFW.GLFW_KEY_SPACE) toggle();
        else if (key == GLFW.GLFW_KEY_LEFT) seek(position - 1);
        else if (key == GLFW.GLFW_KEY_RIGHT) seek(position + 1);
        else if (ctrl && key == GLFW.GLFW_KEY_Z) history(undo, redo);
        else if (ctrl && key == GLFW.GLFW_KEY_Y) history(redo, undo);
        else if (ctrl && key == GLFW.GLFW_KEY_S) save();
        else return super.keyPressed(event);
        return true;
    }

    @Override
    protected void frame(GuiGraphics g) {
        Ui.panel(g, 1, 1, width - 2, height - 2);
        Ui.icon(g, 4, 3, 19);
        g.drawString(font, "Strafer", 26, 4, Ui.ACCENT);
        g.drawString(font, "Editor", 26, 14, Ui.TEXT);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        advance();
        updateSound();
        super.render(g, mouseX, mouseY, delta);
        video.show(position);
        int[] r = video.render(g, 86, 26, width - 198, height - 100);
        g.drawString(font, Ui.time(position) + " / " + Ui.time(project.duration()), r[0] + 3, r[1] + r[3] - 10, Ui.TEXT);
        String format = (project.height == 0 ? clip.height + "p" : project.height + "p") + " \u2022 " + project.fps + " FPS";
        g.drawString(font, format, r[0] + r[2] - font.width(format) - 3, r[1] + r[3] - 10, Ui.TEXT);
        String status = busy || !job.isEmpty() ? job : note + "  |  Auto save: ON";
        g.drawString(font, Ui.fit(font, status, width - 214), 6, height - 13, Ui.MUTED);
    }

    @Override
    public void removed() {
        playing = false;
        video.release();
        stopSound();
    }

    @Override
    public void onClose() {
        save();
        if (!busy) job = "";
        super.onClose();
    }
}
