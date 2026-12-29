package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.media.Project;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Ruler plus Video, Effects, Text and Audio tracks. */
final class Timeline extends AbstractWidget {
    private static final String[] TRACKS = {"Video", "Effect", "Text", "Audio"};
    private static final int LABEL = 40;
    private final EditorScreen editor;

    Timeline(EditorScreen editor, int x, int y, int width) {
        super(x, y, width, 54, Component.literal("Timeline"));
        this.editor = editor;
    }

    private double visible() {
        return Math.max(0.5, editor.project.duration() / editor.zoom);
    }

    private double first() {
        double max = Math.max(0, editor.project.duration() - visible());
        return Math.max(0, Math.min(max, editor.position - visible() / 2));
    }

    private int at(double seconds) {
        return getX() + LABEL + (int) Math.round((seconds - first()) / visible() * (width - LABEL - 2));
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
        Font font = Minecraft.getInstance().font;
        Project p = editor.project;
        Ui.panel(g, getX(), getY(), width, height);
        for (int i = 0; i < TRACKS.length; i++) {
            g.drawString(font, TRACKS[i], getX() + 3, getY() + 11 + i * 11, Ui.MUTED);
        }
        g.enableScissor(getX() + LABEL, getY(), getX() + width - 1, getY() + height);
        double step = visible() > 120 ? 30 : visible() > 40 ? 10 : visible() > 15 ? 5 : 1;
        for (double t = Math.floor(first() / step) * step; t <= first() + visible(); t += step) {
            g.fill(at(t), getY() + 1, at(t) + 1, getY() + 9, Ui.LINE);
            g.drawString(font, (int) t / 60 + ":" + String.format("%02d", (int) t % 60), at(t) + 2, getY() + 1, Ui.MUTED);
        }
        double start = 0;
        for (int i = 0; i < p.segments.size(); i++) {
            Project.Segment s = p.segments.get(i);
            int a = at(start);
            int b = at(start + s.length());
            g.fill(a, getY() + 10, b - 1, getY() + 20, i % 2 == 0 ? 0xFF3B82A0 : 0xFF4A9E6B);
            if (s.speed != 1) g.drawString(font, s.speed + "x", a + 2, getY() + 11, Ui.TEXT);
            if (s.look != 0 || s.blur != 0 || s.transition != 0) {
                int c = (a + b) / 2;
                for (int d = 0; d < 4; d++) {
                    g.fill(c - d, getY() + 22 + d, c + d + 1, getY() + 23 + d, 0xFFC084FC);
                    g.fill(c - d, getY() + 28 - d, c + d + 1, getY() + 29 - d, 0xFFC084FC);
                }
            }
            start += s.length();
        }
        for (int i = 0; i < p.titles.size(); i++) {
            Project.Title t = p.titles.get(i);
            g.fill(at(t.start), getY() + 32, at(t.end), getY() + 42, i == editor.title ? Ui.ACCENT : 0xFF7E3FA0);
            g.drawString(font, font.plainSubstrByWidth(t.text, Math.max(0, at(t.end) - at(t.start) - 2)),
                    at(t.start) + 1, getY() + 33, Ui.TEXT);
        }
        if (!p.music.isEmpty()) g.fill(at(0), getY() + 45, at(p.duration()), getY() + 50, 0xFF2F9E55);
        for (Project.Sound s : p.sounds) g.fill(at(s.at), getY() + 43, at(s.at) + 4, getY() + 52, 0xFFFFD166);
        if (editor.cutFrom >= 0) {
            g.fill(at(Math.min(editor.cutFrom, editor.position)), getY() + 10,
                    at(Math.max(editor.cutFrom, editor.position)), getY() + 20, 0x90E11D48);
        }
        g.fill(at(editor.position), getY(), at(editor.position) + 1, getY() + height, Ui.ACCENT);
        g.disableScissor();
    }

    private void seek(double mouseX) {
        double part = (mouseX - getX() - LABEL) / (width - LABEL - 2);
        editor.seek(first() + Math.max(0, Math.min(1, part)) * visible());
    }

    private double pending = -1;

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        seek(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        pending = event.x();
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        if (pending >= 0) seek(pending);
        pending = -1;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
