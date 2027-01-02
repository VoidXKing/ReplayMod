package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Settings;
import dev.voidx.straferrec.StraferRecClient;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

final class SettingsScreen extends BaseScreen {
    private int columns;
    private int bottom;

    SettingsScreen(Screen parent) {
        super("Strafer REC Settings", parent);
    }

    /** One setting: a name and how to step through its values. */
    private record Row(Supplier<String> label, Runnable back, Runnable forward) {}

    private static int step(int[] values, int now, int by) {
        int at = 0;
        for (int i = 0; i < values.length; i++) if (values[i] <= now) at = i;
        return values[Math.floorMod(at + by, values.length)];
    }

    @Override
    protected void init() {
        Settings s = StraferRecClient.settings;
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(() -> "Video FPS: " + (s.fps == 0 ? "Auto (" + s.fps() + ")" : s.fps),
                () -> s.fps = step(Settings.FPS, s.fps, -1), () -> s.fps = step(Settings.FPS, s.fps, 1)));
        rows.add(new Row(() -> "Size: " + (s.height == 0 ? "Auto (" + s.height() + "p)" : s.height + "p"),
                () -> s.height = step(Settings.HEIGHTS, s.height, -1),
                () -> s.height = step(Settings.HEIGHTS, s.height, 1)));
        rows.add(choice(() -> "Quality: " + new String[]{"Small file", "Good", "Best"}[s.quality],
                () -> s.quality = (s.quality + 2) % 3, () -> s.quality = (s.quality + 1) % 3));
        rows.add(onOff("MP4 at 60 fps max", () -> s.galleryLimit, () -> s.galleryLimit = !s.galleryLimit));
        rows.add(onOff("Mouse pointer", () -> s.pointer, () -> s.pointer = !s.pointer));
        rows.add(onOff("Game sound", () -> s.gameSound, () -> s.gameSound = !s.gameSound));
        rows.add(onOff("3s countdown", () -> s.countdown, () -> s.countdown = !s.countdown));
        rows.add(onOff("REC time in video", () -> s.indicator, () -> s.indicator = !s.indicator));
        rows.add(onOff("Record on world join", () -> s.autoRecord, () -> s.autoRecord = !s.autoRecord));

        columns = width >= 420 ? 2 : 1;
        int w = Math.min(230, (width - 24) / columns);
        int perColumn = (rows.size() + columns - 1) / columns;
        int step = Math.max(15, Math.min(23, (height - 100) / perColumn));
        int left = (width - w * columns) / 2;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int x = left + i / perColumn * w;
            int y = 38 + i % perColumn * step;
            button(x + 2, y, 20, step - 2, "<", row.back());
            button(x + 24, y, w - 48, step - 2, row.label(), row.forward());
            button(x + w - 22, y, 20, step - 2, ">", row.forward());
        }
        bottom = 38 + perColumn * step;
        button(width / 2 - 104, height - 30, 100, 20, "Shader Packs",
                () -> minecraft.setScreen(new ShaderScreen(this)));
        button(width / 2 + 4, height - 30, 100, 20, "Done", this::onClose).selected(() -> true);
    }

    private static Row choice(Supplier<String> label, Runnable back, Runnable forward) {
        return new Row(label, back, forward);
    }

    private static Row onOff(String name, java.util.function.BooleanSupplier value, Runnable flip) {
        return new Row(() -> name + ": " + (value.getAsBoolean() ? "On" : "Off"), flip, flip);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        if (bottom + 22 < height - 30) {
            Settings s = StraferRecClient.settings;
            String note = s.fps() > 60 || s.height() > 720
                    ? "High settings make big files and can slow the game"
                    : "Lower size and FPS = smoother game";
            g.drawCenteredString(font, note, width / 2, bottom + 4, Ui.MUTED);
            g.drawCenteredString(font, "F8 = record / stop     R = videos", width / 2, bottom + 15, Ui.MUTED);
        }
    }

    @Override
    public void removed() {
        StraferRecClient.settings.save();
    }
}
