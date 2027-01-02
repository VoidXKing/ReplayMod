package dev.voidx.straferrec.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.Settings;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Jpeg;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Ffmpeg;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Strafer REC Viewer: all your videos. */
public final class ViewerScreen extends BaseScreen {
    private static final String[] TABS = {"All Videos", "Favorites", "Recent", "Trash"};
    private static final int ROW = 40;
    private static final int BUTTONS = 202;   // width of the buttons of one video

    private List<Library.Clip> all = new ArrayList<>();
    private List<Library.Clip> shown = new ArrayList<>();
    private final Map<String, Identifier> thumbs = new HashMap<>();
    private int tab;
    private int page;
    private int rows;
    private String search = "";
    private long total;
    private boolean savingBefore;

    public ViewerScreen(Screen parent) {
        super("Strafer REC Viewer " + dev.voidx.straferrec.Recorder.version(), parent);
    }

    @Override
    protected void init() {
        all = Library.list();
        total = 0;
        for (Library.Clip c : all) total += c.bytes();
        String find = search.toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (Library.Clip c : all) if (matches(c, tab) && name(c).toLowerCase(Locale.ROOT).contains(find)) shown.add(c);
        rows = Math.max(1, (height - 72) / ROW);
        int pages = Math.max(1, (shown.size() + rows - 1) / rows);
        page = Math.max(0, Math.min(page, pages - 1));

        EditBox box = new EditBox(font, width - 154, 9, 116, 18, Component.literal("Search"));
        box.setValue(search);
        box.setHint(Component.literal("Search..."));
        box.setResponder(v -> {
            if (v.equals(search)) return;
            search = v;
            rebuildWidgets();
        });
        addRenderableWidget(box);
        if (!search.isEmpty()) setInitialFocus(box);
        button(width - 32, 9, 20, 18, "X", this::onClose);

        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            int count = 0;
            for (Library.Clip c : all) if (matches(c, i)) count++;
            button(10, 36 + i * 21, 96, 18, TABS[i] + "  " + count, () -> {
                tab = index;
                page = 0;
                rebuildWidgets();
            }).selected(() -> tab == index);
        }
        button(10, height - 93, 96, 18, () -> StraferRecClient.recorder.isBusy() ? "Stop recording" : "Record (F8)", () -> {
            boolean start = !StraferRecClient.recorder.isBusy();
            StraferRecClient.recorder.toggle();
            if (start && minecraft.level != null) minecraft.setScreen(null);
        });
        button(10, height - 72, 96, 18, "Settings", () -> minecraft.setScreen(new SettingsScreen(this)));
        button(10, height - 51, 96, 18, "Shader Packs", () -> minecraft.setScreen(new ShaderScreen(this)));
        button(10, height - 30, 96, 18, "Folder", () -> {
            Library.folders();
            Util.getPlatform().openPath(Library.ROOT);
        });

        for (int i = 0; i < rows && page * rows + i < shown.size(); i++) {
            Library.Clip c = shown.get(page * rows + i);
            // Narrow windows put the buttons under the name.
            boolean narrow = width < 560;
            int y = 36 + i * ROW + (narrow ? 22 : 10);
            int x = narrow ? Math.min(174, width - BUTTONS - 12) : width - BUTTONS - 12;
            int h = narrow ? 13 : 18;
            if (c.trashed) {
                button(x + 88, y, 54, h, "Restore", () -> {
                    c.trashed = false;
                    Library.save(c);
                    rebuildWidgets();
                });
                button(x + 145, y, 54, h, "Delete", () -> deleteForever(c));
            } else {
                button(x, y, 30, h, "Play", () -> withAvi(this, c, () -> minecraft.setScreen(new PlayerScreen(this, c))));
                button(x + 32, y, 30, h, "Edit", () -> withAvi(this, c, () -> minecraft.setScreen(new EditorScreen(this, c))));
                button(x + 64, y, 42, h, Settings.phone() ? "Gallery" : "MP4", () -> saveMp4(c));
                button(x + 108, y, 40, h, "Rename", () -> minecraft.setScreen(new PromptScreen(this, "Rename video", name(c), v -> {
                    c.name = v;
                    Library.save(c);
                })));
                button(x + 150, y, 36, h, "Delete", () -> {
                    c.trashed = true;
                    Library.save(c);
                    rebuildWidgets();
                });
                button(x + 188, y, 14, h, c.favorite ? "\u2605" : "\u2606", () -> {
                    c.favorite = !c.favorite;
                    Library.save(c);
                    rebuildWidgets();
                });
            }
        }
        button(112, height - 29, 22, 18, "<", () -> {
            page--;
            rebuildWidgets();
        });
        button(136, height - 29, 22, 18, ">", () -> {
            page++;
            rebuildWidgets();
        });
        button(width - 100, height - 29, 88, 18, "Import video", this::importVideos);
        button(width - 138, height - 29, 36, 18, "About", () -> minecraft.setScreen(new AboutScreen(this)));
        button(width - 176, height - 29, 36, 18, "Guide", () -> minecraft.setScreen(new GuideScreen(this)));
    }

    /** Makes an MP4 of the video and puts it where other apps find it. */
    private void saveMp4(Library.Clip c) {
        ExportJob running = ExportJob.current;
        if (running != null && running.running()) {
            minecraft.setScreen(new ProgressScreen(this, running));
            return;
        }
        withAvi(this, c, () -> minecraft.setScreen(
                new ProgressScreen(this, ExportJob.start(c, job -> job.toGallery(0)))));
    }

    static String name(Library.Clip c) {
        return c.name.isBlank() ? "Video " + new SimpleDateFormat("dd MMM HH:mm", Locale.ENGLISH).format(new Date(c.created)) : c.name;
    }

    private static boolean matches(Library.Clip c, int tab) {
        if (tab == 3) return c.trashed;
        if (c.trashed) return false;
        if (tab == 1) return c.favorite;
        if (tab == 2) return System.currentTimeMillis() - c.created < 86_400_000L;
        return true;
    }

    private void deleteForever(Library.Clip c) {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) Library.delete(c);
            minecraft.setScreen(this);
        }, Component.literal("Delete forever?"), Component.literal(name(c))));
    }

    /** Runs the action once the clip is in the mod's own format. Old MP4 recordings are converted. */
    static void withAvi(Screen from, Library.Clip c, Runnable then) {
        Minecraft mc = Minecraft.getInstance();
        if ("avi".equals(c.ext)) {
            then.run();
            return;
        }
        String ffmpeg = Ffmpeg.locate(StraferRecClient.settings.ffmpegPath);
        if (ffmpeg == null) {
            StraferRecClient.recorder.say("Old MP4 video: it needs FFmpeg once");
            return;
        }
        StraferRecClient.recorder.say("Preparing video...");
        Path old = c.video();
        CompletableFuture.runAsync(() -> {
            try {
                Path avi = Library.VIDEOS.resolve(c.id + ".avi");
                Ffmpeg.toAvi(ffmpeg, old, avi, Library.WORK.resolve("convert.log"));
                c.ext = "avi";
                Library.save(c);
                Files.deleteIfExists(c.project());
                Files.delete(old);
                mc.execute(() -> {
                    if (mc.screen == from) then.run();
                });
            } catch (IOException e) {
                StraferRecClient.LOG.error("Conversion failed", e);
                StraferRecClient.recorder.say("Could not prepare this video");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** Copies videos from the media folder into the video list. */
    private void importVideos() {
        List<Path> files = Library.media(".avi", ".mp4", ".mkv", ".webm", ".mov");
        if (files.isEmpty()) {
            StraferRecClient.recorder.say("Put videos in strafer_rec/media first");
            return;
        }
        String ffmpeg = Ffmpeg.locate(StraferRecClient.settings.ffmpegPath);
        CompletableFuture.runAsync(() -> {
            for (Path file : files) {
                try {
                    Library.Clip c = new Library.Clip();
                    c.id = Library.newId();
                    c.ext = "avi";
                    c.name = file.getFileName().toString().replaceAll("\\.[^.]+$", "");
                    c.created = System.currentTimeMillis();
                    if (ffmpeg != null) {
                        Ffmpeg.toAvi(ffmpeg, file, c.video(), Library.WORK.resolve("convert.log"));
                    } else if (file.toString().toLowerCase(Locale.ROOT).endsWith(".avi")) {
                        Files.copy(file, c.video());
                    } else {
                        StraferRecClient.recorder.say("Without FFmpeg only AVI videos can be imported");
                        continue;
                    }
                    try (Avi.Reader reader = new Avi.Reader(c.video()); Jpeg jpeg = new Jpeg();
                         NativeImage small = new NativeImage(192, 108, false)) {
                        c.seconds = reader.frames() / reader.fps;
                        c.width = reader.width;
                        c.height = reader.height;
                        Jpeg.Picture p = jpeg.decode(reader.jpeg(reader.picture(reader.frames() / 3)));
                        for (int y = 0; y < 108; y++) {
                            for (int x = 0; x < 192; x++) {
                                small.setPixelABGR(x, y, p.pixels[y * p.height / 108 * p.width + x * p.width / 192]);
                            }
                        }
                        small.writeToFile(c.thumb());
                    }
                    Library.save(c);
                    Files.move(file, file.resolveSibling(file.getFileName() + ".imported"));
                } catch (IOException e) {
                    StraferRecClient.LOG.error("Import failed for {}", file, e);
                    StraferRecClient.recorder.say("This video could not be imported");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }).thenRun(() -> minecraft.execute(() -> {
            if (minecraft.screen == this) rebuildWidgets();
        }));
    }

    private Identifier thumb(Library.Clip c) {
        if (thumbs.containsKey(c.id)) return thumbs.get(c.id);
        Identifier id = null;
        if (Files.exists(c.thumb())) {
            try (InputStream in = Files.newInputStream(c.thumb())) {
                NativeImage image = NativeImage.read(in);
                id = Identifier.fromNamespaceAndPath(StraferRecClient.MOD_ID, "thumb/" + thumbs.size());
                minecraft.getTextureManager().register(id, new DynamicTexture(() -> "strafer_rec thumb", image));
            } catch (IOException e) {
                StraferRecClient.LOG.warn("Bad thumbnail for {}", c.id, e);
            }
        }
        thumbs.put(c.id, id);
        return id;
    }

    @Override
    public void tick() {
        boolean saving = StraferRecClient.recorder.isSaving();
        if (savingBefore && !saving) rebuildWidgets();
        savingBefore = saving;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        for (int i = 0; i < rows && page * rows + i < shown.size(); i++) {
            Ui.box(g, 112, 36 + i * ROW, width - 122, ROW - 3, Ui.CARD);
        }
        super.render(g, mouseX, mouseY, delta);
        if (height >= 240) {
            g.drawString(font, "Storage used", 12, 123, Ui.MUTED);
            g.drawString(font, String.format("%.1f MB", total / 1e6), 12, 134, Ui.TEXT);
        }
        for (int i = 0; i < rows && page * rows + i < shown.size(); i++) {
            Library.Clip c = shown.get(page * rows + i);
            int y = 36 + i * ROW;
            Identifier id = thumb(c);
            if (id != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, id, 115, y + 3, 0f, 0f, 55, 31, 192, 108, 192, 108);
            } else {
                Ui.icon(g, 128, y + 4, 28);
            }
            boolean narrow = width < 560;
            int room = narrow ? width - 188 : width - BUTTONS - 12 - 178;
            String date = new SimpleDateFormat("dd/MM/yy HH:mm").format(new Date(c.created));
            String size = String.format("%d:%02d  %.1f MB", (int) c.seconds / 60, (int) c.seconds % 60, c.bytes() / 1e6);
            g.drawString(font, Ui.fit(font, name(c), room), 174, y + 3, Ui.TEXT);
            g.drawString(font, Ui.fit(font, narrow ? date + "  " + size : date, room), 174, y + (narrow ? 13 : 14), Ui.MUTED);
            if (!narrow) g.drawString(font, Ui.fit(font, size, room), 174, y + 25, Ui.MUTED);
        }
        String status = StraferRecClient.recorder.isSaving() ? "Saving video..."
                : !StraferRecClient.recorder.message().isEmpty() ? StraferRecClient.recorder.message()
                : shown.isEmpty() ? "No videos yet. Press F8 in a world." : "";
        g.drawString(font, Ui.fit(font, status, width - 346), 164, height - 24, Ui.MUTED);
    }

    @Override
    public void removed() {
        for (Identifier id : thumbs.values()) if (id != null) minecraft.getTextureManager().release(id);
        thumbs.clear();
    }
}
