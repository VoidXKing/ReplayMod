package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Recorder;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/** About the mod and its developer. */
final class AboutScreen extends BaseScreen {
    AboutScreen(Screen parent) {
        super("About", parent);
    }

    @Override
    protected void init() {
        button(width / 2 - 104, height - 30, 100, 20, "Guide", () -> minecraft.setScreen(new GuideScreen(this)));
        button(width / 2 + 4, height - 30, 100, 20, "Back", this::onClose);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        int middle = width / 2;
        Ui.icon(g, middle - 24, 38, 48);
        g.drawCenteredString(font, "Strafer REC " + Recorder.version(), middle, 92, Ui.TEXT);
        g.drawCenteredString(font, "Developer: VoidX", middle, 106, Ui.ACCENT);
        g.drawCenteredString(font, "Record, watch and edit videos inside Minecraft.", middle, 124, Ui.TEXT);
        g.drawCenteredString(font, "Computer and phone.", middle, 136, Ui.MUTED);
    }
}
