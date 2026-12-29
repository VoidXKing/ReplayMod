package dev.voidx.straferrec.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

final class SeekBar extends AbstractWidget {
    private final DoubleSupplier part;
    private final DoubleConsumer seek;
    private double dragged = -1;

    SeekBar(int x, int y, int width, DoubleSupplier part, DoubleConsumer seek) {
        super(x, y, width, 10, Component.literal("Seek"));
        this.part = part;
        this.seek = seek;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
        double p = dragged >= 0 ? dragged : part.getAsDouble();
        int head = getX() + (int) (Math.max(0, Math.min(1, p)) * (width - 4));
        g.fill(getX(), getY() + 4, getX() + width, getY() + 6, 0x80FFFFFF);
        g.fill(getX(), getY() + 4, head, getY() + 6, Ui.ACCENT);
        Ui.box(g, head, getY() + 1, 5, 8, 0xFFFFFFFF);
    }

    private double at(double mouseX) {
        return Math.max(0, Math.min(1, (mouseX - getX()) / width));
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        dragged = at(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        dragged = at(event.x());
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        if (dragged >= 0) seek.accept(dragged);
        dragged = -1;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
