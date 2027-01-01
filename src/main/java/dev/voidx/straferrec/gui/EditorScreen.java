package dev.voidx.straferrec.gui;

import com.google.gson.Gson;
import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.Settings;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Composer;
import dev.voidx.straferrec.engine.Export;
import dev.voidx.straferrec.engine.Sounds;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.media.Ffmpeg;
import dev.voidx.straferrec.media.Project;
import dev.voidx.straferrec.media.Srt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The video editor. Preview in the middle, the buttons of one group on the right, the timeline
 * below and the groups along the bottom, so that everything can be tapped with a finger.
 */
final class EditorScreen extends BaseScreen {
    private static final Gson GSON = new Gson();
    private static final String[] TABS = {"Clip", "Frame", "Color", "FX", "Text", "Audio", "Out"};
    private static volatile String job = "";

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
    private int panelPage;
    private Project.Segment copied;
    private boolean playing;
    private long startedAt;
    private double startedFrom;
    private Effects.Font letterSheet;
    private String note = "Ready";
    private String toast = "";
    private long toastUntil;
    private AudioPlayer sound;
    private volatile String previewKey = "";
    private volatile boolean previewReady;
    private volatile boolean previewBuilding;
    private boolean previewSilent;
    private int selected;
    private int[] previewArea = new int[4];
    private static final Path PREVIEW = Library.WORK.resolve("preview.wav");

    EditorScreen(Screen parent, Library.Clip clip) {
        super("Editor", parent);
        this.clip = clip;
        project = Library.project(clip);
    }

    /** A place in the panel: one wide control or half a row. */
    private record Item(boolean wide, Consumer<int[]> add) {}

    private Item action(String label, Runnable run) {
        return action(() -> label, run);
    }

    private Item action(Supplier<String> label, Runnable run) {
        return new Item(false, r -> button(r[0], r[1], r[2], r[3], label, run));
    }

    private Item wide(Supplier<String> label, Runnable run) {
        return new Item(true, r -> button(r[0], r[1], r[2], r[3], label, run));
    }

    /** "- name value +", with the middle button putting the usual value back. */
    private Item stepper(String name, IntSupplier value, IntConsumer set, int step, int min, int max, int usual) {
        return new Item(true, r -> {
            button(r[0], r[1], 20, r[3], "-", () -> edit(() -> set.accept(Math.max(min, value.getAsInt() - step))));
            button(r[0] + 21, r[1], r[2] - 42, r[3], () -> name + " " + value.getAsInt(), () -> edit(() -> set.accept(usual)));
            button(r[0] + r[2] - 20, r[1], 20, r[3], "+", () -> edit(() -> set.accept(Math.min(max, value.getAsInt() + step))));
        });
    }

    @Override
    protected void init() {
        if (letterSheet == null) letterSheet = Composer.gameFont();
        // Top bar
        button(3, 3, 20, 18, "X", this::onClose);
        button(25, 3, 26, 18, "<<", () -> seek(position - 1));
        button(53, 3, 38, 18, () -> playing ? "Pause" : "Play", this::toggle);
        button(93, 3, 26, 18, ">>", () -> seek(position + 1));
        button(121, 3, 32, 18, "Undo", () -> history(undo, redo));
        button(155, 3, 32, 18, "Redo", () -> history(redo, undo));
        button(width - 111, 3, 18, 18, "?", () -> minecraft.setScreen(new GuideScreen(this)));
        button(width - 91, 3, 34, 18, "Save", this::save);
        button(width - 55, 3, 52, 18, "Export", this::export).selected(() -> true);

        // Groups
        int w = (width - 6) / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            button(3 + i * w, height - 21, w - 2, 18, TABS[i], () -> {
                tab = index;
                panelPage = 0;
                rebuildWidgets();
            }).selected(() -> tab == index);
        }

        panel();
        addRenderableWidget(new Timeline(this, 3, height - 78, width - 6));
        show();
    }

    private int panelWidth() {
        return Math.max(118, Math.min(170, width / 3));
    }

    /** Lays the controls of the chosen group out in rows, in pages when they do not fit. */
    private void panel() {
        List<Item> items = items();
        int x = width - panelWidth() - 3;
        int top = 24;
        int space = height - 80 - top;
        int rowHeight = 18;
        int fit = Math.max(2, space / rowHeight);

        List<List<Item>> rows = new ArrayList<>();
        for (Item item : items) {
            List<Item> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (!item.wide && last != null && last.size() == 1 && !last.get(0).wide) {
                last.add(item);
            } else {
                rows.add(new ArrayList<>(List.of(item)));
            }
        }
        int perPage = rows.size() > fit ? fit - 1 : fit;
        int pages = Math.max(1, (rows.size() + perPage - 1) / perPage);
        panelPage = Math.floorMod(panelPage, pages);
        for (int i = 0; i < perPage && panelPage * perPage + i < rows.size(); i++) {
            List<Item> row = rows.get(panelPage * perPage + i);
            int y = top + i * rowHeight;
            int width = panelWidth();
            for (int n = 0; n < row.size(); n++) {
                int half = width / 2;
                int[] r = row.get(n).wide ? new int[]{x, y, width, rowHeight - 2}
                        : new int[]{x + n * half, y, half - 1, rowHeight - 2};
                row.get(n).add.accept(r);
            }
        }
        if (pages > 1) {
            int page = panelPage;
            button(x, top + perPage * rowHeight, panelWidth(), rowHeight - 2,
                    "More " + (page + 1) + "/" + pages, () -> {
                        panelPage++;
                        rebuildWidgets();
                    });
        }
    }

    private List<Item> items() {
        List<Item> l = new ArrayList<>();
        Project.Segment s = segment();
        switch (tab) {
            case 0 -> {
                l.add(action("Split", () -> edit(() -> note = project.split(position) ? "Split" : "Move away from the edge first")));
                l.add(action(() -> cutFrom < 0 ? "Cut" : "Cut to here", this::cut));
                l.add(action("Copy", () -> {
                    copied = segment().copy();
                    message("Part copied");
                }));
                l.add(action("Paste", () -> {
                    if (copied == null) message("Copy a part first");
                    else edit(() -> project.segments.add(project.indexAt(position) + 1, copied.copy()));
                }));
                l.add(action("Delete", () -> {
                    if (project.segments.size() < 2) message("Split first, then delete a part");
                    else edit(() -> project.segments.remove(project.indexAt(position)));
                }));
                l.add(action("Join video", this::merge));
                l.add(action("Move <", () -> move(-1)));
                l.add(action("Move >", () -> move(1)));
                l.add(action("Freeze 2s", () -> edit(() -> project.freezeAt(position, 2))));
                l.add(action(() -> segment().reverse ? "Forward" : "Reverse", () -> edit(() -> {
                    segment().reverse = !segment().reverse;
                    message(segment().reverse ? "Reversed parts have no sound" : "Forward again");
                })));
                l.add(wide(() -> "Speed " + segment().speed + "x",
                        () -> edit(() -> segment().speed = next(Project.SPEEDS, segment().speed))));
                l.add(action("Zoom +", () -> zoom = Math.min(16, zoom * 2)));
                l.add(action("Zoom -", () -> zoom = Math.max(1, zoom / 2)));
            }
            case 1 -> {
                l.add(wide(() -> "Shape: " + Project.ASPECTS[project.aspect], () -> edit(() -> project.aspect = (project.aspect + 1) % Project.ASPECTS.length)));
                l.add(wide(() -> project.fill ? "Fill the shape" : "Fit with bars", () -> edit(() -> project.fill = !project.fill)));
                l.add(stepper("Zoom %", () -> segment().zoom, v -> segment().zoom = v, 10, 100, 400, 100));
                l.add(stepper("Left/Right", () -> segment().panX, v -> segment().panX = v, 20, -100, 100, 0));
                l.add(stepper("Up/Down", () -> segment().panY, v -> segment().panY = v, 20, -100, 100, 0));
                l.add(action("Turn", () -> edit(() -> segment().rotate = (segment().rotate + 1) % 4)));
                l.add(action("Mirror", () -> edit(() -> segment().flipH = !segment().flipH)));
                l.add(action("Flip", () -> edit(() -> segment().flipV = !segment().flipV)));
                l.add(action("Reset", () -> edit(() -> {
                    Project.Segment p = segment();
                    p.zoom = 100;
                    p.panX = p.panY = p.rotate = 0;
                    p.flipH = p.flipV = false;
                })));
            }
            case 2 -> {
                l.add(wide(() -> "Filter: " + Project.LOOKS[segment().look % Project.LOOKS.length],
                        () -> edit(() -> segment().look = (segment().look + 1) % Project.LOOKS.length)));
                l.add(wide(() -> "Mood: " + Project.SHADERS[segment().shader % Project.SHADERS.length],
                        () -> edit(() -> segment().shader = (segment().shader + 1) % Project.SHADERS.length)));
                l.add(stepper("Bright", () -> segment().brightness, v -> segment().brightness = v, 10, -100, 100, 0));
                l.add(stepper("Contrast", () -> segment().contrast, v -> segment().contrast = v, 10, -100, 100, 0));
                l.add(stepper("Colors", () -> segment().saturation, v -> segment().saturation = v, 10, -100, 100, 0));
                l.add(stepper("Warmth", () -> segment().warmth, v -> segment().warmth = v, 10, -100, 100, 0));
                l.add(stepper("Opacity", () -> segment().opacity, v -> segment().opacity = v, 10, 10, 100, 100));
                l.add(wide(() -> "Use on all parts", () -> edit(() -> {
                    Project.Segment from = segment();
                    for (Project.Segment p : project.segments) {
                        p.look = from.look;
                        p.shader = from.shader;
                        p.brightness = from.brightness;
                        p.contrast = from.contrast;
                        p.saturation = from.saturation;
                        p.warmth = from.warmth;
                    }
                    message("Color used on all parts");
                })));
            }
            case 3 -> {
                l.add(wide(() -> "Effect: " + Project.EFFECTS[segment().effect % Project.EFFECTS.length],
                        () -> edit(() -> segment().effect = (segment().effect + 1) % Project.EFFECTS.length)));
                l.add(stepper("Strength", () -> segment().strength, v -> segment().strength = v, 1, 1, 3, 2));
                l.add(wide(() -> "Transition: " + Project.TRANSITIONS[segment().transition % Project.TRANSITIONS.length],
                        () -> edit(() -> {
                            int i = project.indexAt(position);
                            segment().transition = (segment().transition + 1) % Project.TRANSITIONS.length;
                            // Show it half way: at its very start the picture may be all black.
                            position = project.startOf(i) + Math.min(0.25, project.segments.get(i).length() / 2);
                        })));
                l.add(stepper("Motion blur", () -> segment().blur, v -> segment().blur = v, 1, 0, 3, 0));
                l.add(wide(() -> "Effect off", () -> edit(() -> {
                    segment().effect = 0;
                    segment().transition = 0;
                    segment().blur = 0;
                })));
            }
            case 4 -> textItems(l);
            case 5 -> audioItems(l, s);
            default -> {
                l.add(wide(() -> "Size: " + (project.height == 0 ? "original" : project.height + "p"),
                        () -> edit(() -> project.height = nextValue(Project.HEIGHTS, project.height))));
                l.add(wide(() -> project.fps + " FPS", () -> edit(() -> project.fps = nextValue(Project.RATES, project.fps))));
                l.add(wide(() -> new String[]{"Small file", "Good quality", "Best quality"}[project.quality],
                        () -> edit(() -> project.quality = (project.quality + 1) % 3)));
                l.add(wide(() -> "YouTube video", () -> edit(() -> preset(1, 720, 30))));
                l.add(wide(() -> "YouTube Shorts", () -> edit(() -> preset(2, 720, 30))));
                l.add(action("Chapter", () -> edit(() -> {
                    project.chapters.add(position);
                    message("Chapter at " + Ui.time(position));
                })));
                l.add(action("Copy list", this::copyChapters));
                l.add(action("Photo", () -> screenshot(false)));
                l.add(action("Thumbnail", () -> screenshot(true)));
                l.add(new Item(true, r -> name(r[0], r[1], r[2], r[3])));
            }
        }
        return l;
    }

    private void textItems(List<Item> l) {
        l.add(action("Add text", () -> addText("Text", 2, 2, 0, 0, 0)));
        l.add(action("Subscribe", () -> addText("SUBSCRIBE", 2, 2, 1, 2, 3)));
        l.add(action("Like", () -> addText("LIKE THE VIDEO", 2, 0, 2, 3, 3)));
        l.add(action("Name tag", () -> addText("VoidX", 1, 2, 0, 2, 4)));
        if (title >= 0 && title < project.titles.size()) {
            Project.Title t = project.titles.get(title);
            l.add(new Item(true, r -> {
                EditBox box = new EditBox(font, r[0] + 1, r[1], r[2] - 2, r[3], Component.literal("Text"));
                box.setMaxLength(80);
                box.setValue(t.text);
                box.setResponder(v -> {
                    t.text = v;
                    autoSave();
                    show();
                });
                addRenderableWidget(box);
            }));
            l.add(stepper("Size", () -> t.size, v -> t.size = v, 1, 1, 5, 2));
            l.add(action(() -> new String[]{"Top", "Middle", "Bottom"}[t.position], () -> edit(() -> t.position = (t.position + 1) % 3)));
            l.add(action(() -> Project.COLOR_NAMES[t.color % Project.COLORS.length], () -> edit(() -> t.color = (t.color + 1) % Project.COLORS.length)));
            l.add(action(() -> Project.FONTS[t.font % Project.FONTS.length], () -> edit(() -> t.font = (t.font + 1) % Project.FONTS.length)));
            l.add(action(() -> "Anim " + Project.ANIMATIONS[t.animation % Project.ANIMATIONS.length],
                    () -> edit(() -> t.animation = (t.animation + 1) % Project.ANIMATIONS.length)));
            l.add(action("Start here", () -> edit(() -> t.start = Math.min(position, t.end - 0.2))));
            l.add(action("End here", () -> edit(() -> t.end = Math.max(position, t.start + 0.2))));
            l.add(stepper("Move X", () -> t.moveX, v -> t.moveX = v, 5, -45, 45, 0));
            l.add(stepper("Move Y", () -> t.moveY, v -> t.moveY = v, 5, -90, 90, 0));
            l.add(action("Next text", () -> {
                title = (title + 1) % project.titles.size();
                seek(project.titles.get(title).start + 0.5);
                rebuildWidgets();
            }));
            l.add(action("Remove", () -> edit(() -> {
                project.titles.remove(t);
                title = project.titles.size() - 1;
            })));
        }
        l.add(action("Import SRT", () -> pick("Choose subtitles (.srt)", new String[]{".srt"}, this::importSubtitles)));
        l.add(action("Save SRT", this::exportSubtitles));
        l.add(action("Sticker", () -> pick("Choose a picture (PNG or JPG)", new String[]{".png", ".jpg", ".jpeg"},
                path -> project.picture = path)));
        if (!project.picture.isEmpty()) {
            l.add(action("No sticker", () -> edit(() -> project.picture = "")));
            l.add(stepper("Sticker %", () -> project.pictureSize, v -> project.pictureSize = v, 4, 4, 100, 16));
            l.add(wide(() -> "Sticker place " + (project.pictureSpot + 1) + "/9",
                    () -> edit(() -> project.pictureSpot = (project.pictureSpot + 1) % 9)));
        }
    }

    private void audioItems(List<Item> l, Project.Segment s) {
        l.add(stepper("Video vol", () -> segment().volume, v -> segment().volume = v, 25, 0, 200, 100));
        l.add(action(() -> segment().fadeIn ? "Fade in: on" : "Fade in", () -> edit(() -> segment().fadeIn = !segment().fadeIn)));
        l.add(action(() -> segment().fadeOut ? "Fade out: on" : "Fade out", () -> edit(() -> segment().fadeOut = !segment().fadeOut)));
        l.add(action("Add music", () -> pickSound(true)));
        l.add(action("Add SFX", () -> pickSound(false)));
        if (!project.music.isEmpty()) {
            l.add(stepper("Music vol", () -> project.musicVolume, v -> project.musicVolume = v, 25, 0, 200, 100));
            l.add(action(() -> project.musicFade ? "Soft: on" : "Soft ends", () -> edit(() -> project.musicFade = !project.musicFade)));
            l.add(action("No music", () -> edit(() -> project.music = "")));
        }
        if (!project.sounds.isEmpty()) {
            selected = Math.max(0, Math.min(selected, project.sounds.size() - 1));
            Project.Sound e = project.sounds.get(selected);
            l.add(wide(() -> "SFX " + (selected + 1) + "/" + project.sounds.size(), () -> {
                selected = (selected + 1) % project.sounds.size();
                seek(project.sounds.get(selected).at);
                rebuildWidgets();
            }));
            l.add(stepper("SFX vol", () -> e.volume, v -> e.volume = v, 25, 25, 200, 100));
            l.add(action("Move here", () -> edit(() -> e.at = position)));
            l.add(action("Remove SFX", () -> edit(() -> project.sounds.remove(e))));
        }
    }

    private void name(int x, int y, int w, int h) {
        EditBox box = new EditBox(font, x + 1, y, w - 2, h, Component.literal("Video name"));
        box.setMaxLength(60);
        box.setValue(project.name);
        box.setResponder(v -> {
            project.name = v;
            autoSave();
        });
        addRenderableWidget(box);
    }

    private void preset(int aspect, int height, int fps) {
        project.aspect = aspect;
        project.fill = true;
        project.height = height;
        project.fps = fps;
        project.quality = 1;
        message(aspect == 2 ? "Shorts: tall 9:16" : "YouTube: 16:9");
    }

    private static double next(double[] values, double now) {
        for (double v : values) if (v > now + 0.001) return v;
        return values[0];
    }

    private static int nextValue(int[] values, int now) {
        for (int i = 0; i < values.length; i++) if (values[i] == now) return values[(i + 1) % values.length];
        return values[0];
    }

    private Project.Segment segment() {
        return project.segments.get(project.indexAt(position));
    }

    /** A short message in the middle of the screen. */
    private void message(String text) {
        note = text;
        toast = text;
        toastUntil = System.currentTimeMillis() + 1800;
    }

    /** Every change goes through here so it can be undone. */
    private void edit(Runnable change) {
        stopSound();
        remember();
        playing = false;
        change.run();
        position = Math.max(0, Math.min(position, project.duration()));
        autoSave();
        rebuildWidgets();
    }

    private void remember() {
        undo.push(GSON.toJson(project));
        if (undo.size() > 50) undo.removeLast();
        redo.clear();
    }

    private void history(Deque<String> from, Deque<String> to) {
        if (from.isEmpty()) {
            message("Nothing to undo or redo");
            return;
        }
        playing = false;
        stopSound();
        to.push(GSON.toJson(project));
        project = GSON.fromJson(from.pop(), Project.class);
        position = Math.min(position, project.duration());
        autoSave();
        rebuildWidgets();
    }

    private void move(int by) {
        int i = project.indexAt(position);
        int j = i + by;
        if (j < 0 || j >= project.segments.size()) {
            message("No part on that side");
            return;
        }
        edit(() -> {
            java.util.Collections.swap(project.segments, i, j);
            position = project.startOf(j);
        });
    }

    private void cut() {
        if (cutFrom < 0) {
            cutFrom = position;
            message("Move to the end, then press Cut to here");
            return;
        }
        double a = Math.min(cutFrom, position);
        double b = Math.max(cutFrom, position);
        cutFrom = -1;
        edit(() -> {
            message(project.cut(a, b) ? "Cut" : "Selection is too small or is the whole video");
            position = a;
        });
    }

    private void addText(String text, int size, int place, int color, int style, int animation) {
        edit(() -> {
            Project.Title t = new Project.Title();
            t.text = text;
            t.size = size;
            t.position = place;
            t.color = color;
            t.font = style;
            t.animation = animation;
            t.start = Math.max(0, Math.min(position, project.duration() - 0.5));
            t.end = Math.min(project.duration(), t.start + 3);
            project.titles.add(t);
            title = project.titles.size() - 1;
            panelPage = 0;
        });
    }

    private void importSubtitles(String path) {
        try {
            List<Project.Title> found = Srt.read(Files.readString(Path.of(path), StandardCharsets.UTF_8));
            project.titles.addAll(found);
            title = project.titles.size() - 1;
            message(found.size() + " subtitles added");
            autoSave();
        } catch (IOException e) {
            message("That subtitle file could not be read");
        }
    }

    private void exportSubtitles() {
        if (project.titles.isEmpty()) {
            message("Add some text first");
            return;
        }
        try {
            Path file = Library.MEDIA.resolve(Library.newId() + ".srt");
            Library.folders();
            Files.writeString(file, Srt.write(project.titles), StandardCharsets.UTF_8);
            message("Saved in the media folder");
        } catch (IOException e) {
            message("Could not save subtitles");
        }
    }

    /** YouTube chapter lines, ready to paste into a description. */
    private void copyChapters() {
        if (project.chapters.isEmpty()) {
            message("Press Chapter at each new topic first");
            return;
        }
        StringBuilder out = new StringBuilder("00:00 Start\n");
        int n = 1;
        for (double at : project.chapters.stream().sorted().toList()) {
            if (at < 1) continue;
            out.append(String.format("%02d:%02d Part %d%n", (int) at / 60, (int) at % 60, ++n));
        }
        minecraft.keyboardHandler.setClipboard(out.toString());
        message("Chapter list copied");
    }

    private void merge() {
        playing = false;
        minecraft.setScreen(new PickerScreen(this, "Add a video", () -> Library.list().stream().filter(c -> !c.trashed && "avi".equals(c.ext))
                .map(c -> new PickerScreen.Item(ViewerScreen.name(c), c.id)).collect(Collectors.toList()),
                item -> Library.list().stream().filter(c -> c.id.equals(item.path)).findFirst().ifPresent(c -> {
                    remember();
                    project.segments.add(new Project.Segment(c.video().toString(), 0, c.seconds));
                    autoSave();
                })));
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
            remember();
            if (music) {
                project.music = path;
            } else {
                project.sounds.add(new Project.Sound(path, at));
                selected = project.sounds.size() - 1;
            }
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

    private void pick(String heading, String[] endings, Consumer<String> use) {
        playing = false;
        minecraft.setScreen(new PickerScreen(this, heading, () -> Library.media(endings).stream()
                .map(p -> new PickerScreen.Item(p.getFileName().toString(), p.toString()))
                .collect(Collectors.toList()), item -> {
            remember();
            use.accept(item.path);
            autoSave();
        }));
    }

    private Project copy() {
        return GSON.fromJson(GSON.toJson(project), Project.class);
    }

    /** Sets up the preview again after the edit changed. */
    private void show() {
        if (project.segments.isEmpty()) return;
        int[] size = project.size(clip.width, clip.height);
        // The preview is drawn small so it stays quick on phones.
        int h = Math.min(size[1], Settings.phone() ? 270 : 480) & ~3;
        int w = (size[0] * h / size[1]) & ~3;
        video.edit(copy(), w, h, letterSheet);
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

    private boolean write() {
        try {
            Files.writeString(clip.project(), GSON.toJson(project));
            return true;
        } catch (IOException e) {
            StraferRecClient.LOG.warn("Could not save project", e);
            return false;
        }
    }

    private void autoSave() {
        write();
    }

    private void save() {
        message(write() ? "Saved \u2713  (Export makes the video)" : "Could not save");
    }

    /** A still picture of the edit: as large as the video, or 1280x720 for YouTube. */
    private void screenshot(boolean thumbnail) {
        Project copy = copy();
        if (thumbnail) {
            copy.aspect = 1;
            copy.fill = true;
        }
        int[] size = thumbnail ? new int[]{1280, 720} : copy.size(clip.width, clip.height);
        double time = position;
        Effects.Font letters = letterSheet;
        message("Saving picture...");
        new Thread(() -> {
            try (Composer composer = new Composer(copy, size[0], size[1], letters);
                 NativeImage image = new NativeImage(size[0], size[1], false)) {
                int[] pixels = composer.frame(time);
                MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
                Library.folders();
                image.writeToFile(Library.SHOTS.resolve(Library.newId() + ".png"));
                job = "Picture saved in screenshots";
            } catch (IOException ex) {
                StraferRecClient.LOG.error("Screenshot failed", ex);
                job = "Picture failed";
            }
        }, "strafer-rec-shot").start();
    }

    private void export() {
        ExportJob running = ExportJob.current;
        playing = false;
        stopSound();
        if (running != null && running.running()) {
            minecraft.setScreen(new ProgressScreen(this, running));
            return;
        }
        write();
        Project copy = copy();
        Effects.Font letters = letterSheet;
        int[] size = copy.size(clip.width, clip.height);
        Library.Clip out = new Library.Clip();
        out.id = Library.newId();
        out.ext = "avi";
        out.name = copy.name;
        out.created = System.currentTimeMillis();
        out.width = size[0];
        out.height = size[1];
        out.seconds = Math.max(1, Math.round(copy.duration() * copy.fps)) / (double) copy.fps;
        String ffmpeg = StraferRecClient.settings.ffmpegPath;
        ExportJob export = new ExportJob(out);
        Thread thread = new Thread(() -> {
            try {
                Export.run(copy, out.width, out.height, letters, Library.WORK, out.video(),
                        percent -> export.percent = percent);
                thumbnail(copy, letters, out);
                Library.save(out);
                // A computer that already has FFmpeg also gets an MP4 to share.
                String tool = Ffmpeg.locate(ffmpeg);
                if (tool != null) {
                    Path folder = Library.ROOT.resolve("exports");
                    Files.createDirectories(folder);
                    Ffmpeg.toMp4(tool, out.video(), folder.resolve(out.id + ".mp4"), Library.WORK.resolve("mp4.log"));
                }
                export.done = true;
            } catch (IOException | RuntimeException ex) {
                StraferRecClient.LOG.error("Export failed", ex);
                export.error = ex.getMessage() == null ? "See latest.log" : ex.getMessage();
            } catch (OutOfMemoryError ex) {
                export.error = "Not enough memory: choose a smaller size";
            } catch (InterruptedException ex) {
                export.error = "Cancelled";
            }
        }, "strafer-rec-export");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        export.thread = thread;
        ExportJob.current = export;
        thread.start();
        minecraft.setScreen(new ProgressScreen(this, export));
    }

    private static void thumbnail(Project p, Effects.Font letters, Library.Clip out) throws IOException {
        try (Composer composer = new Composer(p, 192, 108, letters); NativeImage image = new NativeImage(192, 108, false)) {
            int[] pixels = composer.frame(out.seconds / 3);
            MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
            image.writeToFile(out.thumb());
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        // Tapping the picture plays or pauses.
        int[] r = previewArea;
        if (event.x() >= r[0] && event.x() < r[0] + r[2] && event.y() >= r[1] && event.y() < r[1] + r[3]) {
            toggle();
            return true;
        }
        return false;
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
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        advance();
        updateSound();
        super.render(g, mouseX, mouseY, delta);
        video.show(position);
        previewArea = video.render(g, 3, 24, width - panelWidth() - 9, height - 24 - 91);
        int[] r = previewArea;
        String clock = Ui.time(position) + " / " + Ui.time(project.duration());
        String status = !job.isEmpty() ? job : note;
        g.drawString(font, clock, 5, height - 89, Ui.TEXT);
        g.drawString(font, Ui.fit(font, status, width - panelWidth() - 18 - font.width(clock)),
                12 + font.width(clock), height - 89, Ui.MUTED);
        if (System.currentTimeMillis() < toastUntil) {
            int w = Math.min(width - 20, font.width(toast) + 24);
            int x = r[0] + Math.max(0, (r[2] - w) / 2);
            Ui.panel(g, x, r[1] + r[3] / 2 - 11, w, 22);
            g.drawCenteredString(font, Ui.fit(font, toast, w - 8), x + w / 2, r[1] + r[3] / 2 - 4, Ui.TEXT);
        }
    }

    @Override
    public void removed() {
        playing = false;
        video.release();
        stopSound();
    }

    @Override
    public void onClose() {
        write();
        job = "";
        super.onClose();
    }
}
