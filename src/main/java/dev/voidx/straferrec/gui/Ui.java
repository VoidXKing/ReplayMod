package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Recorder;
import dev.voidx.straferrec.StraferRecClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Dark glass look with a red accent. */
public final class Ui {
    public static final int ACCENT = 0xFFE11D48;
    public static final int TEXT = 0xFFF4F4F6;
    public static final int MUTED = 0xFFA8A8B3;
    public static final int PANEL = 0xC0101016;
    public static final int CARD = 0x80262630;
    public static final int LINE = 0x38FFFFFF;
    public static final Identifier ICON = Identifier.fromNamespaceAndPath(StraferRecClient.MOD_ID, "icon.png");

    private Ui() {}

    public static void box(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 1, y, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        box(g, x, y, w, h, PANEL);
        g.fill(x + 1, y, x + w - 1, y + 1, LINE);
    }

    public static void icon(GuiGraphics g, int x, int y, int size) {
        g.blit(RenderPipelines.GUI_TEXTURED, ICON, x, y, 0f, 0f, size, size, 128, 128, 128, 128);
    }

    public static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width(".."))) + "..";
    }

    public static String time(double seconds) {
        int s = (int) seconds;
        return String.format("%02d:%02d.%d", s / 60, s % 60, (int) ((seconds - s) * 10));
    }

    /** Corner messages. The recording icon is optional because it would appear in the video. */
    public static void status(GuiGraphics g, Recorder r) {
        Font font = Minecraft.getInstance().font;
        String text = "";
        if (r.isArmed()) text = "Starting in " + r.startsIn();
        else if (r.isPaused()) text = "Paused: window size changed";
        else if (r.isRecording()) {
            if (StraferRecClient.settings.indicator) {
                long s = (long) r.seconds();
                text = String.format("%02d:%02d", s / 60, s % 60);
            }
        } else if (r.isSaving()) text = "Saving video" + ".".repeat((int) (System.currentTimeMillis() / 300 % 4));
        else text = r.message();
        if (text.isEmpty()) return;
        int w = font.width(text) + 32;
        int x = r.isRecording() || r.isArmed() ? 6 : g.guiWidth() - w - 6;
        panel(g, x, 6, w, 24);
        icon(g, x + 4, 8, 20);
        g.drawString(font, text, x + 28, 14, TEXT);
    }
}
