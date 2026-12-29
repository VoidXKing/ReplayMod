package dev.voidx.straferrec.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

final class HelpScreen extends BaseScreen {
    private static final String[] LINES = {
            "Space = play/pause.  Left/Right = 1s.  Click timeline to jump.",
            "Split: cuts the clip in two at the red line.",
            "Cut: press at the start, move, press again at the end.",
            "Copy / Paste: repeat a part.  Delete: remove a part.",
            "Merge: add another video at the end.",
            "Speed, Volume, Filter, Trans, Effect: change that part.",
            "Text: adds text for 3 seconds. Edit it on the right.",
            "Logo: picture in the corner.  Music volume: Clip tab.",
            "+BGM / +SFX / Logo use files from the media folder.",
            "Ctrl+Z undo, Ctrl+Y redo, Ctrl+S save.",
            "Export makes a new MP4. Size/FPS are in the Video tab.",
    };

    HelpScreen(Screen parent) {
        super("How to edit", parent);
    }

    @Override
    protected void init() {
        button(width / 2 - 50, height - 30, 100, 20, "OK", this::onClose);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        int step = Math.min(16, (height - 72) / LINES.length);
        for (int i = 0; i < LINES.length; i++) g.drawString(font, LINES[i], 14, 38 + i * step, Ui.TEXT);
    }
}
