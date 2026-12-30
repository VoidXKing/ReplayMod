package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Settings;
import dev.voidx.straferrec.StraferRecClient;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

final class SettingsScreen extends BaseScreen {
    SettingsScreen(Screen parent) {
        super("Strafer REC Settings", parent);
    }

    @Override
    protected void init() {
        Settings s = StraferRecClient.settings;
        int x = width / 2 - 130;
        button(x, 38, 260, 20, () -> "Recording FPS: " + (s.fps == 0 ? "Auto (" + s.fps() + ")" : s.fps),
                () -> s.fps = s.fps == 0 ? 20 : s.fps == 20 ? 30 : 0);
        button(x, 60, 260, 20, () -> "Recording size: " + (s.height == 0 ? "Auto (" + s.height() + "p)" : s.height + "p"),
                () -> s.height = s.height == 0 ? 360 : s.height == 360 ? 480 : s.height == 480 ? 720 : 0);
        button(x, 82, 260, 20, () -> "Quality: " + new String[]{"Small file", "Good", "Best"}[s.quality],
                () -> s.quality = (s.quality + 1) % 3);
        button(x, 104, 260, 20, "3 second countdown", () -> s.countdown = !s.countdown).toggle(() -> s.countdown);
        button(x, 126, 260, 20, "REC icon (shows in video)", () -> s.indicator = !s.indicator).toggle(() -> s.indicator);
        button(x, 148, 260, 20, "Record when I join a world", () -> s.autoRecord = !s.autoRecord).toggle(() -> s.autoRecord);
        button(width / 2 - 50, height - 30, 100, 20, "Done", this::onClose).selected(() -> true);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, "Lower size and FPS = smoother game", width / 2, 176, Ui.MUTED);
        g.drawCenteredString(font, "F8 = record / stop     R = videos", width / 2, 190, Ui.MUTED);
    }

    @Override
    public void removed() {
        StraferRecClient.settings.save();
    }
}
