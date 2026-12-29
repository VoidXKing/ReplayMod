package com.replaymod.core.gui;

import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.container.GuiContainer;
import de.johni0702.minecraft.gui.element.GuiButton;
import de.johni0702.minecraft.gui.utils.lwjgl.Point;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Flat glass button with a live label and an optional "selected" state or on/off switch. */
public class GlassButton extends GuiButton {
    private final Supplier<String> text;
    private final BooleanSupplier selected;
    private final boolean toggle;

    public GlassButton(GuiContainer container, Supplier<String> text, BooleanSupplier selected, boolean toggle) {
        super(container);
        this.text = text;
        this.selected = selected;
        this.toggle = toggle;
    }

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        int w = size.getWidth();
        int h = size.getHeight();
        boolean hover = isMouseHovering(new Point(renderInfo.mouseX, renderInfo.mouseY));
        boolean on = selected.getAsBoolean();
        int fill = on && !toggle ? 0xb0b01c3c : hover ? 0x90404050 : 0x70262630;
        renderer.drawRect(1, 0, w - 2, h, fill);
        renderer.drawRect(0, 1, 1, h - 2, fill);
        renderer.drawRect(w - 1, 1, 1, h - 2, fill);
        renderer.drawRect(1, 0, w - 2, 1, 0x38ffffff);
        if (hover || (on && !toggle)) renderer.drawRect(2, h - 1, w - 4, 1, 0xffe11d48);
        if (toggle) {
            renderer.drawString(6, (h - 8) / 2, 0xfff4f4f6, text.get());
            int x = w - 30;
            renderer.drawRect(x, h / 2 - 5, 24, 10, on ? 0xffe11d48 : 0xff55555f);
            renderer.drawRect(on ? x + 15 : x + 1, h / 2 - 4, 8, 8, 0xffffffff);
        } else {
            renderer.drawCenteredString(w / 2, (h - 8) / 2, 0xfff4f4f6, text.get());
        }
    }
}
