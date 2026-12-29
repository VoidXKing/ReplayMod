package com.replaymod.replay.gui.screen;

import com.replaymod.replay.ReplayModReplay;
import de.johni0702.minecraft.gui.container.GuiPanel;
import de.johni0702.minecraft.gui.container.GuiScreen;
import de.johni0702.minecraft.gui.element.GuiButton;
import de.johni0702.minecraft.gui.element.GuiLabel;
import de.johni0702.minecraft.gui.layout.CustomLayout;
import de.johni0702.minecraft.gui.layout.VerticalLayout;

/** How to use: shown the first time, and from the Video Viewer. */
public class GuiStraferGuide extends GuiScreen {
    private static final String[] LINES = {
            "RECORD: just play. M adds a marker. Save and Quit keeps the video.",
            "WATCH: press Play on a video. P = play / pause.",
            "F5 switches you made while recording are replayed too.",
            "MOUSE: click the bottom bar to jump. Drag the slider for speed.",
            "MAKE AN MP4:",
            "1. Go to the start. Press I (view) and O (time).",
            "2. Go to the end. Press I and O again.",
            "3. Press H to preview, then the Render button.",
            "Delete = remove keyframe.  Ctrl+Z = undo.  Ctrl+Y = redo.",
            "C = clear keyframes.  X = saved paths.  N = thumbnail.",
            "SHADERS: turn them on in Iris before you render.",
            "CHUNKS: only chunks loaded while recording exist in the video.",
            "Motion blur and view lock are in Settings (top right).",
    };

    public GuiStraferGuide(ReplayModReplay mod) {
        setTitle(new GuiLabel().setText("STRAFER REC  -  How to Use"));
        setBackground(Background.TRANSPARENT);

        final GuiPanel text = new GuiPanel(this).setLayout(new VerticalLayout().setSpacing(4));
        for (String line : LINES) {
            text.addElements(null, new GuiLabel().setText(line));
        }
        final GuiButton next = new GuiButton(this).setSize(160, 20).setLabel("Open Video Viewer")
                .onClick(() -> new GuiStraferViewer(mod).display());

        setLayout(new CustomLayout<GuiScreen>() {
            @Override
            protected void layout(GuiScreen container, int width, int height) {
                pos(text, width / 2 - width(text) / 2, 28);
                pos(next, width / 2 - 80, height - 26);
            }
        });
    }
}
