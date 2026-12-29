package dev.voidx.straferrec.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

public abstract class BaseScreen extends Screen {
    protected final Screen parent;
    private final String heading;

    protected BaseScreen(String heading, Screen parent) {
        super(Component.literal(heading));
        this.heading = heading;
        this.parent = parent;
    }

    protected GButton button(int x, int y, int w, int h, String label, Runnable action) {
        return addRenderableWidget(GButton.of(x, y, w, h, label, action));
    }

    protected GButton button(int x, int y, int w, int h, Supplier<String> label, Runnable action) {
        return addRenderableWidget(new GButton(x, y, w, h, label, action));
    }

    protected void frame(GuiGraphics g) {
        Ui.panel(g, 4, 4, width - 8, height - 8);
        g.fill(5, 30, width - 5, 31, Ui.ACCENT);
        Ui.icon(g, 9, 7, 21);
        g.drawString(font, heading, 36, 14, Ui.TEXT);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        if (minecraft.level == null) renderPanorama(g, delta);
        renderBlurredBackground(g);
        g.fill(0, 0, width, height, 0x55000000);
        frame(g);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
