package dev.voidx.straferrec.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Glass button with a live label, optional selected state or on/off switch. */
public final class GButton extends AbstractWidget {
    private final Supplier<String> label;
    private final Runnable action;
    private BooleanSupplier selected = () -> false;
    private boolean toggle;
    private boolean icon;

    public GButton(int x, int y, int w, int h, Supplier<String> label, Runnable action) {
        super(x, y, w, h, Component.literal(label.get()));
        this.label = label;
        this.action = action;
    }

    public static GButton of(int x, int y, int w, int h, String label, Runnable action) {
        return new GButton(x, y, w, h, () -> label, action);
    }

    public GButton selected(BooleanSupplier value) {
        selected = value;
        return this;
    }

    public GButton toggle(BooleanSupplier value) {
        selected = value;
        toggle = true;
        return this;
    }

    public GButton withIcon() {
        icon = true;
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
        Font font = Minecraft.getInstance().font;
        boolean hot = active && isHoveredOrFocused();
        boolean on = selected.getAsBoolean();
        Ui.box(g, getX(), getY(), width, height, on && !toggle ? 0xC0B01C3C : hot ? 0xB0454555 : 0x90262630);
        g.fill(getX() + 1, getY(), getX() + width - 1, getY() + 1, Ui.LINE);
        if (hot || (on && !toggle)) g.fill(getX() + 2, getY() + height - 1, getX() + width - 2, getY() + height, Ui.ACCENT);
        int color = active ? Ui.TEXT : 0xFF66666F;
        int ty = getY() + (height - 8) / 2;
        String text = label.get();
        if (toggle) {
            g.drawString(font, Ui.fit(font, text, width - 38), getX() + 6, ty, color);
            int x = getX() + width - 30;
            int y = getY() + height / 2 - 5;
            Ui.box(g, x, y, 24, 10, on ? Ui.ACCENT : 0xFF55555F);
            g.fill(on ? x + 15 : x + 1, y + 1, on ? x + 23 : x + 9, y + 9, 0xFFFFFFFF);
        } else if (icon) {
            Ui.icon(g, getX() + 2, getY() + 2, height - 4);
            g.drawCenteredString(font, Ui.fit(font, text, width - height - 4), getX() + (width + height) / 2 - 2, ty, color);
        } else {
            g.drawCenteredString(font, Ui.fit(font, text, width - 2), getX() + width / 2, ty, color);
        }
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        action.run();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!active || !visible || !isFocused() || !event.isSelection()) return false;
        action.run();
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
