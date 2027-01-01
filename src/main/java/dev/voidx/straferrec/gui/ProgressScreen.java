package dev.voidx.straferrec.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/** The loading screen shown while a video is exported. */
final class ProgressScreen extends BaseScreen {
    private final ExportJob job;
    private boolean finishedShown;

    ProgressScreen(Screen parent, ExportJob job) {
        super("Export", parent);
        this.job = job;
    }

    @Override
    protected void init() {
        finishedShown = !job.running();
        int y = height - 34;
        if (job.running()) {
            button(width / 2 - 104, y, 100, 22, "Cancel", () -> {
                Thread t = job.thread;
                if (t != null) t.interrupt();
                onClose();
            });
            button(width / 2 + 4, y, 100, 22, "Keep editing", this::onClose);
        } else if (job.done) {
            button(width / 2 - 104, y, 100, 22, "Watch",
                    () -> minecraft.setScreen(new PlayerScreen(parent, job.out))).selected(() -> true);
            button(width / 2 + 4, y, 100, 22, "Back", this::onClose);
        } else {
            button(width / 2 - 50, y, 100, 22, "Back", this::onClose);
        }
    }

    @Override
    public void tick() {
        if (!finishedShown && !job.running()) rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        int middle = width / 2;
        int y = Math.max(40, height / 2 - 50);
        long now = System.currentTimeMillis();
        // The icon moves while work is going on, so nobody thinks the game froze.
        int bounce = job.running() ? (int) (Math.abs(Math.sin(now / 250.0)) * 6) : 0;
        Ui.icon(g, middle - 20, y - bounce, 40);
        String head = job.error != null ? "Export failed" : job.done ? "Video saved!" : "Exporting your video...";
        g.drawCenteredString(font, head, middle, y + 48, job.error != null ? Ui.ACCENT : Ui.TEXT);
        int w = Math.min(260, width - 40);
        Ui.box(g, middle - w / 2, y + 62, w, 12, 0xFF33333D);
        int filled = w * (job.done ? 100 : job.percent) / 100;
        if (filled > 2) Ui.box(g, middle - w / 2, y + 62, filled, 12, Ui.ACCENT);
        String under;
        if (job.error != null) {
            under = job.error;
        } else if (job.done) {
            under = "It is in your video list.";
        } else {
            long spent = now - job.started;
            under = job.percent + "%";
            if (job.percent >= 5) under += "   about " + (spent * (100 - job.percent) / job.percent / 1000 + 1) + " s left";
        }
        g.drawCenteredString(font, Ui.fit(font, under, width - 16), middle, y + 80, Ui.MUTED);
    }
}
