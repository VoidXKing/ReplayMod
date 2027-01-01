package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.shaders.Modrinth;
import dev.voidx.straferrec.shaders.ShaderPacks;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Shader packs: the ones in the folder, and more from Modrinth. */
public final class ShaderScreen extends BaseScreen {
    private static final String SITE = "https://modrinth.com/shaders";

    private boolean online;
    private int page;
    private String words = "";
    private Modrinth.Page results;
    private String message = "";
    private volatile boolean working;
    private int rows;

    ShaderScreen(Screen parent) {
        super("Shader Packs", parent);
    }

    @Override
    protected void init() {
        button(10, 34, 90, 18, "My shaders", () -> show(false)).selected(() -> !online);
        button(102, 34, 90, 18, "Download", () -> show(true)).selected(() -> online);
        button(width - 100, 34, 90, 18, "Modrinth site",
                () -> ConfirmLinkScreen.confirmLinkNow(this, SITE));
        rows = Math.max(1, (height - 112) / 21);
        if (online) online();
        else installed();
        button(10, height - 28, 22, 18, "<", () -> turn(-1));
        button(34, height - 28, 22, 18, ">", () -> turn(1));
        button(width - 60, height - 28, 50, 18, "Back", this::onClose);
    }

    private void installed() {
        List<String> packs = ShaderPacks.list();
        page = Math.max(0, Math.min(page, (packs.size() - 1) / rows));
        String active = ShaderPacks.active();
        for (int i = 0; i < rows && page * rows + i < packs.size(); i++) {
            String pack = packs.get(page * rows + i);
            button(width - 70, 56 + i * 21, 60, 19, pack.equals(active) ? "In use" : "Apply", () -> apply(pack))
                    .selected(() -> pack.equals(active));
        }
        button(60, height - 28, 84, 18, "Shaders off", () -> apply(null));
        button(146, height - 28, 76, 18, "Open folder", () -> {
            ShaderPacks.list();
            Util.getPlatform().openPath(ShaderPacks.FOLDER);
        });
    }

    private void online() {
        EditBox box = new EditBox(font, 10, 56, width - 84, 18, Component.literal("Search shaders"));
        box.setMaxLength(60);
        box.setValue(words);
        box.setHint(Component.literal("Shader name..."));
        box.setResponder(v -> words = v);
        addRenderableWidget(box);
        button(width - 70, 56, 60, 18, "Search", () -> {
            page = 0;
            search();
        });
        rows = Math.max(1, (height - 134) / 21);
        if (results == null) return;
        for (int i = 0; i < rows && i < results.packs().size(); i++) {
            Modrinth.Pack pack = results.packs().get(i);
            button(width - 82, 78 + i * 21, 72, 19, "Download", () -> download(pack));
        }
    }

    private void show(boolean more) {
        online = more;
        page = 0;
        message = "";
        rebuildWidgets();
        if (online && results == null) search();
    }

    private void turn(int by) {
        if (working) return;
        page = Math.max(0, page + by);
        if (online) {
            if (results != null && page * rows >= results.total()) page -= by;
            search();
        } else {
            rebuildWidgets();
        }
    }

    private void apply(String pack) {
        if (!ShaderPacks.irisInstalled()) {
            message = "To use shaders, add the Iris and Sodium mods to your game";
        } else if (ShaderPacks.apply(pack)) {
            message = pack == null ? "Shaders are off" : "Shader on. Record now and it is in your video";
        } else {
            message = "Choose it in Video Settings > Shader Packs";
        }
        rebuildWidgets();
    }

    /** Runs the network work away from the game thread. */
    private void background(String doing, Task task) {
        if (working) return;
        working = true;
        message = doing;
        CompletableFuture.runAsync(() -> {
            try {
                task.run();
            } catch (IOException | RuntimeException e) {
                StraferRecClient.LOG.warn("Modrinth", e);
                message = "Did not work: " + (e.getMessage() == null ? "check the internet" : e.getMessage());
            } finally {
                working = false;
                minecraft.execute(() -> {
                    if (minecraft.screen == this) rebuildWidgets();
                });
            }
        });
    }

    private interface Task {
        void run() throws IOException;
    }

    private void search() {
        String text = words;
        int offset = page * rows;
        int limit = rows;
        background("Searching...", () -> {
            results = Modrinth.search(text, offset, Math.max(1, limit));
            message = results.total() + " shader packs";
        });
    }

    private void download(Modrinth.Pack pack) {
        String game = SharedConstants.getCurrentVersion().name();
        background("Downloading " + pack.title() + "...", () -> {
            Modrinth.download(pack, game, ShaderPacks.FOLDER,
                    percent -> message = "Downloading " + pack.title() + " " + percent + "%");
            message = pack.title() + " is in My shaders";
        });
    }

    /** Zips dropped on the window (computers only). */
    @Override
    public void onFilesDrop(List<Path> files) {
        int added = 0;
        for (Path file : files) {
            if (!ShaderPacks.isShaderPack(file)) continue;
            try {
                Files.createDirectories(ShaderPacks.FOLDER);
                Files.copy(file, ShaderPacks.FOLDER.resolve(file.getFileName()));
                added++;
            } catch (IOException e) {
                StraferRecClient.LOG.warn("Could not add {}", file, e);
            }
        }
        message = added > 0 ? "Added " + added : "That file is not a new shader pack";
        rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        if (online) {
            if (results != null) {
                for (int i = 0; i < rows && i < results.packs().size(); i++) {
                    Modrinth.Pack p = results.packs().get(i);
                    String line = p.title() + "  by " + p.author();
                    g.drawString(font, Ui.fit(font, line, width - 100), 12, 84 + i * 21, Ui.TEXT);
                }
            }
        } else {
            List<String> packs = ShaderPacks.list();
            for (int i = 0; i < rows && page * rows + i < packs.size(); i++) {
                g.drawString(font, Ui.fit(font, packs.get(page * rows + i), width - 90), 12, 62 + i * 21, Ui.TEXT);
            }
            if (packs.isEmpty()) g.drawString(font, "No shader packs yet. Press Download.", 12, 62, Ui.MUTED);
        }
        String note = !message.isEmpty() ? message
                : ShaderPacks.irisInstalled() ? "Shaders change the game while you record"
                : "Iris mod not found: packs download, but need Iris to work";
        g.drawString(font, Ui.fit(font, note, width - 20), 10, height - 41, Ui.MUTED);
    }
}
