package com.replaymod.replay.gui.screen;

import com.replaymod.core.ReplayMod;
import com.replaymod.core.gui.GlassButton;
import com.replaymod.core.gui.GuiReplaySettings;
import com.replaymod.core.utils.Utils;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replaystudio.replay.ReplayFile;
import com.replaymod.replaystudio.replay.ReplayMetaData;
import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.container.GuiScreen;
import de.johni0702.minecraft.gui.element.GuiImage;
import de.johni0702.minecraft.gui.element.GuiLabel;
import de.johni0702.minecraft.gui.element.GuiTextField;
import de.johni0702.minecraft.gui.function.Click;
import de.johni0702.minecraft.gui.layout.CustomLayout;
import de.johni0702.minecraft.gui.layout.VerticalLayout;
import de.johni0702.minecraft.gui.popup.GuiYesNoPopup;
import de.johni0702.minecraft.gui.utils.Colors;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import de.johni0702.minecraft.gui.versions.Image;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.replaymod.replay.ReplayModReplay.LOGGER;

/** Strafer REC Viewer: the list of recorded videos. */
public class GuiStraferViewer extends GuiScreen {
    private static final int ALL = 0;
    private static final int FAVORITES = 1;
    private static final int RECENT = 2;
    private static final int TRASH = 3;
    private static final String[] TABS = {"All Videos", "Favorites", "Recent", "Trash"};
    private static final String[] SORTS = {"Newest", "Oldest", "Name"};
    private static final int MAX_ROWS = 10;
    private static final int ROW = 40;

    private static class Video {
        Path path;
        boolean trashed;
        long date;
        long bytes;
        int seconds;
        boolean playable;
        Image thumb;
    }

    private final ReplayModReplay mod;
    private final Path folder;
    private final List<Video> videos = new CopyOnWriteArrayList<>();
    private final Set<String> favorites = new HashSet<>();
    private final Video[] slots = new Video[MAX_ROWS];
    private final Video[] shownThumb = new Video[MAX_ROWS];
    private final GuiImage[] thumbs = new GuiImage[MAX_ROWS];
    private int tab = ALL;
    private int sort;
    private int page;
    private int pages = 1;
    private int rows = 1;
    private volatile boolean loading = true;
    private String message = "";

    private final GuiTextField search = new GuiTextField(this).setHint("Search...");

    public GuiStraferViewer(ReplayModReplay mod) {
        this.mod = mod;
        try {
            folder = mod.getCore().folders.getReplayFolder();
        } catch (IOException e) {
            throw new RuntimeException("Cannot open the video folder", e);
        }
        readFavorites();

        final GlassButton close = button("X", () -> getMinecraft().openScreen(null));
        final GlassButton[] tabs = new GlassButton[TABS.length];
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            tabs[i] = new GlassButton(this, () -> TABS[index] + "  " + count(index), () -> tab == index, false);
            tabs[i].onClick(() -> {
                tab = index;
                page = 0;
            });
        }
        final GlassButton settings = button("Settings", () ->
                new GuiReplaySettings(toMinecraft(), mod.getCore().getSettingsRegistry()).display());
        final GlassButton help = button("How to Use", () -> new GuiStraferGuide(mod).display());
        final GlassButton advanced = button("Render Queue", () -> new GuiReplayViewer(mod).display());
        final GlassButton previous = button("<", () -> page = Math.max(0, page - 1));
        final GlassButton next = button(">", () -> page = Math.min(pages - 1, page + 1));
        final GlassButton order = new GlassButton(this, () -> "Sort: " + SORTS[sort], () -> false, false);
        order.onClick(() -> sort = (sort + 1) % SORTS.length);

        final GlassButton[][] actions = new GlassButton[MAX_ROWS][4];
        for (int i = 0; i < MAX_ROWS; i++) {
            final int slot = i;
            thumbs[i] = new GuiImage(this).setTexture(ReplayMod.TEXTURE);
            actions[i][0] = new GlassButton(this, () -> tab == TRASH ? "Undo" : "Play", () -> false, false);
            actions[i][0].onClick(() -> play(slots[slot]));
            actions[i][1] = button("Rename", () -> rename(slots[slot]));
            actions[i][2] = button("Delete", () -> delete(slots[slot]));
            actions[i][3] = new GlassButton(this,
                    () -> isFavorite(slots[slot]) ? "\u2605" : "\u2606", () -> false, false);
            actions[i][3].onClick(() -> toggleFavorite(slots[slot]));
        }

        setLayout(new CustomLayout<GuiScreen>() {
            @Override
            protected void layout(GuiScreen container, int width, int height) {
                rows = Math.max(1, Math.min(MAX_ROWS, (height - 68) / ROW));
                refresh();
                pos(search, width - 152, 9);
                size(search, 112, 18);
                pos(close, width - 32, 9);
                size(close, 18, 18);
                for (int i = 0; i < tabs.length; i++) {
                    pos(tabs[i], 10, 38 + i * 21);
                    size(tabs[i], 94, 18);
                }
                GlassButton[] bottom = {settings, help, advanced};
                for (int i = 0; i < bottom.length; i++) {
                    pos(bottom[i], 10, height - 72 + i * 21);
                    size(bottom[i], 94, 18);
                }
                pos(previous, 112, height - 29);
                size(previous, 24, 18);
                pos(next, 140, height - 29);
                size(next, 24, 18);
                pos(order, width - 100, height - 29);
                size(order, 88, 18);

                int[] widths = {34, 44, 40, 18};
                for (int i = 0; i < MAX_ROWS; i++) {
                    Video video = slots[i];
                    int y = 38 + i * ROW;
                    int x = width - 14 - 145;
                    for (int b = 0; b < 4; b++) {
                        boolean visible = video != null && !(b == 1 && video.trashed) && !(b == 3 && video.trashed);
                        pos(actions[i][b], visible ? x : -1000, visible ? y + 9 : -1000);
                        size(actions[i][b], widths[b], 18);
                        x += widths[b] + 3;
                    }
                    boolean hasThumb = video != null && video.thumb != null;
                    if (hasThumb && shownThumb[i] != video) {
                        thumbs[i].setTexture(video.thumb);
                        shownThumb[i] = video;
                    }
                    pos(thumbs[i], hasThumb ? 114 : -1000, hasThumb ? y + 2 : -1000);
                    size(thumbs[i], hasThumb ? 56 : 0, hasThumb ? 32 : 0);
                }
            }
        });

        load();
    }

    private GlassButton button(String label, Runnable action) {
        GlassButton button = new GlassButton(this, () -> label, () -> false, false);
        button.onClick(action);
        return button;
    }

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        if (renderInfo.layer == 0) {
            int width = size.getWidth();
            int height = size.getHeight();
            renderer.drawRect(4, 4, width - 8, height - 8, 0xb0101016);
            renderer.drawRect(4, 4, width - 8, 28, 0x40ffffff, 0x40ffffff, 0x08ffffff, 0x08ffffff);
            renderer.drawRect(4, 32, width - 8, 1, 0xffe11d48);
            renderer.drawRect(108, 34, 1, height - 40, 0x30ffffff);
            renderer.bindTexture(ReplayMod.LOGO_FAVICON);
            renderer.drawTexturedRect(9, 8, 0, 0, 22, 22, 164, 164, 164, 164);
            renderer.drawString(36, 10, 0xffff4d6d, "Strafer REC");
            renderer.drawString(36, 21, 0xffffffff, "Viewer");

            long total = 0;
            for (Video video : videos) total += video.bytes;
            renderer.drawString(12, 126, 0xffa8a8b3, "Storage used");
            renderer.drawString(12, 137, 0xffffffff, megabytes(total));

            for (int i = 0; i < rows; i++) {
                Video video = slots[i];
                if (video == null) continue;
                int y = 38 + i * ROW;
                renderer.drawRect(111, y - 1, width - 118, ROW - 2, 0x55262630);
                renderer.drawRect(111, y - 1, width - 118, 1, 0x30ffffff);
                if (video.thumb == null) {
                    renderer.drawRect(114, y + 2, 56, 32, 0x80000000);
                    renderer.bindTexture(ReplayMod.LOGO_FAVICON);
                    renderer.drawTexturedRect(130, y + 6, 0, 0, 24, 24, 164, 164, 164, 164);
                }
                int room = width - 176 - 161;
                renderer.drawString(176, y + 3, 0xffffffff, fit(name(video), room));
                renderer.drawString(176, y + 14, 0xffa8a8b3,
                        fit(new SimpleDateFormat("dd/MM/yy HH:mm").format(new Date(video.date)), room));
                renderer.drawString(176, y + 25, 0xffa8a8b3,
                        fit(String.format("%d:%02d  %s", video.seconds / 60, video.seconds % 60, megabytes(video.bytes)), room));
            }
            String status = loading ? "Loading..." : !message.isEmpty() ? message
                    : slots[0] == null ? "No videos here. Play a world to record one." : "Page " + (page + 1) + "/" + pages;
            renderer.drawString(170, height - 24, 0xffa8a8b3, fit(status, width - 280));
        }
        super.draw(renderer, size, renderInfo);
    }

    private String fit(String text, int width) {
        net.minecraft.client.font.TextRenderer font = getMinecraft().textRenderer;
        if (font.getWidth(text) <= width) return text;
        while (!text.isEmpty() && font.getWidth(text + "..") > width) text = text.substring(0, text.length() - 1);
        return text + "..";
    }

    private static String megabytes(long bytes) {
        return String.format("%.1f MB", bytes / 1_000_000.0);
    }

    private static String name(Video video) {
        return Utils.fileNameToReplayName(video.path.getFileName().toString());
    }

    private boolean matches(Video video, int which) {
        if (which == TRASH) return video.trashed;
        if (video.trashed) return false;
        if (which == FAVORITES) return isFavorite(video);
        if (which == RECENT) return System.currentTimeMillis() - video.date < 24L * 60 * 60 * 1000;
        return true;
    }

    private int count(int which) {
        int count = 0;
        for (Video video : videos) if (matches(video, which)) count++;
        return count;
    }

    private void refresh() {
        String filter = search.getText().toLowerCase();
        List<Video> shown = new ArrayList<>();
        for (Video video : videos) {
            if (matches(video, tab) && name(video).toLowerCase().contains(filter)) shown.add(video);
        }
        Comparator<Video> byDate = Comparator.comparingLong(v -> v.date);
        shown.sort(sort == 0 ? byDate.reversed() : sort == 1 ? byDate
                : Comparator.comparing((Video v) -> name(v).toLowerCase()));
        pages = Math.max(1, (shown.size() + rows - 1) / rows);
        page = Math.min(page, pages - 1);
        for (int i = 0; i < MAX_ROWS; i++) {
            int index = page * rows + i;
            slots[i] = i < rows && index < shown.size() ? shown.get(index) : null;
        }
    }

    private void load() {
        Thread thread = new Thread(() -> {
            scan(folder, false);
            scan(folder.resolve("trash"), true);
            loading = false;
        }, "strafer-rec-viewer");
        thread.setDaemon(true);
        thread.start();
    }

    private void scan(Path dir, boolean trashed) {
        File[] files = dir.toFile().listFiles((d, n) -> n.toLowerCase().endsWith(".mcpr"));
        if (files == null) return;
        for (File file : files) {
            try (ReplayFile replay = ReplayMod.instance.files.open(file.toPath())) {
                ReplayMetaData meta = replay.getMetaData();
                if (meta == null) continue;
                Video video = new Video();
                video.path = file.toPath();
                video.trashed = trashed;
                video.date = meta.getDate();
                video.bytes = file.length();
                video.seconds = meta.getDuration() / 1000;
                video.playable = ReplayMod.isCompatible(meta.getFileFormatVersion(), meta.getRawProtocolVersionOr0());
                InputStream thumb = replay.getThumbBytes().orNull();
                if (thumb != null) {
                    try (InputStream in = thumb) {
                        video.thumb = Image.read(in);
                    }
                }
                videos.add(video);
            } catch (Exception e) {
                LOGGER.error("Could not load video {}", file.getName(), e);
            }
        }
    }

    private void play(Video video) {
        if (video == null) return;
        if (video.trashed) {
            move(video, folder.resolve(video.path.getFileName()), false);
        } else if (!video.playable) {
            message = "Made with another Minecraft version";
        } else {
            try {
                mod.startReplay(video.path.toFile());
            } catch (IOException e) {
                LOGGER.error("Could not play {}", video.path, e);
                message = "Could not open this video";
            }
        }
    }

    private void move(Video video, Path target, boolean trashed) {
        try {
            if (Files.exists(target)) {
                message = "A video with that name already exists";
                return;
            }
            Files.createDirectories(target.getParent());
            Files.move(video.path, target);
            boolean favorite = favorites.remove(video.path.getFileName().toString());
            if (favorite) favorites.add(target.getFileName().toString());
            video.path = target;
            video.trashed = trashed;
            writeFavorites();
            message = "";
        } catch (IOException e) {
            LOGGER.error("Could not move {}", video.path, e);
            message = "That did not work";
        }
    }

    private void rename(Video video) {
        if (video == null) return;
        final GuiTextField field = new GuiTextField().setSize(200, 20).setFocused(true).setText(name(video));
        final GuiYesNoPopup popup = GuiYesNoPopup.open(this,
                new GuiLabel().setText("New name").setColor(Colors.BLACK), field
        ).setYesLabel("Rename").setNoLabel("Cancel");
        ((VerticalLayout) popup.getInfo().getLayout()).setSpacing(7);
        field.onEnter(() -> popup.getYesButton().onClick(new Click(-1, -1, 0, 0)));
        popup.onAccept(() -> {
            String name = field.getText().trim();
            if (!name.isEmpty()) {
                move(video, Utils.replayNameToPath(video.path.getParent(), name), false);
            }
        });
    }

    /** First Delete moves to Trash. Delete inside Trash removes the file for good. */
    private void delete(Video video) {
        if (video == null) return;
        if (!video.trashed) {
            move(video, folder.resolve("trash").resolve(video.path.getFileName()), true);
            return;
        }
        GuiYesNoPopup.open(this,
                new GuiLabel().setText("Delete forever?").setColor(Colors.BLACK),
                new GuiLabel().setText(name(video)).setColor(Colors.BLACK)
        ).setYesLabel("Delete").setNoLabel("Cancel").onAccept(() -> {
            try {
                Files.delete(video.path);
                videos.remove(video);
            } catch (IOException e) {
                LOGGER.error("Could not delete {}", video.path, e);
                message = "Could not delete";
            }
        });
    }

    private boolean isFavorite(Video video) {
        return video != null && favorites.contains(video.path.getFileName().toString());
    }

    private void toggleFavorite(Video video) {
        if (video == null) return;
        String file = video.path.getFileName().toString();
        if (!favorites.remove(file)) favorites.add(file);
        writeFavorites();
    }

    private void readFavorites() {
        Path file = folder.resolve("strafer_favorites.txt");
        try {
            if (Files.exists(file)) favorites.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOGGER.warn("Could not read favorites", e);
        }
    }

    private void writeFavorites() {
        try {
            Files.write(folder.resolve("strafer_favorites.txt"), favorites, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Could not save favorites", e);
        }
    }
}
