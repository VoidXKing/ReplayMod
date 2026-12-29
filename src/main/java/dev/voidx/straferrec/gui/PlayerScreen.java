package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.Ffmpeg;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** A normal video player. Controls hide while you watch. */
final class PlayerScreen extends BaseScreen {
    private final Library.Clip clip;
    private final VideoSurface video = new VideoSurface();
    private final List<AbstractWidget> controls = new ArrayList<>();
    private String ffmpeg;
    private Process sound;
    private boolean hasSound;
    private double position;
    private long movedAt = System.currentTimeMillis();
    private double lastMouseX;
    private double lastMouseY;

    PlayerScreen(Screen parent, Library.Clip clip) {
        super(clip.name.isBlank() ? clip.id : clip.name, parent);
        this.clip = clip;
    }

    @Override
    protected void init() {
        boolean first = ffmpeg == null;
        if (first) {
            ffmpeg = Ffmpeg.locate(StraferRecClient.settings.ffmpegPath);
            if (ffmpeg != null) {
                try {
                    hasSound = Ffmpeg.probe(ffmpeg, clip.video()).audio;
                } catch (IOException e) {
                    StraferRecClient.LOG.warn("Cannot read video", e);
                }
            }
        }
        controls.clear();
        int y = height - 24;
        controls.add(addRenderableWidget(new SeekBar(12, height - 38, width - 24,
                () -> position / Math.max(0.1, clip.seconds), p -> seek(p * clip.seconds))));
        controls.add(button(12, y, 40, 18, () -> video.playing ? "Pause" : "Play", this::toggle));
        controls.add(button(56, y, 30, 18, "-5s", () -> seek(position - 5)));
        controls.add(button(90, y, 30, 18, "+5s", () -> seek(position + 5)));
        controls.add(button(width - 128, y, 54, 18, "Edit", () -> {
            pause();
            minecraft.setScreen(new EditorScreen(parent, clip));
        }));
        controls.add(button(width - 70, y, 58, 18, "Back", this::onClose));
        if (first) play();
        else seek(position);
    }

    private void play() {
        if (position >= clip.seconds - 0.1) position = 0;
        video.open(ffmpeg, clip.video(), position, 1, 0);
        video.playing = true;
        startSound();
    }

    private void pause() {
        video.playing = false;
        stopSound();
    }

    private void toggle() {
        if (video.playing) pause();
        else play();
    }

    private void seek(double to) {
        boolean playing = video.playing;
        position = Math.max(0, Math.min(Math.max(0, clip.seconds - 0.05), to));
        stopSound();
        video.open(ffmpeg, clip.video(), position, 1, 0);
        video.playing = playing;
        if (playing) startSound();
    }

    private void startSound() {
        stopSound();
        if (!hasSound) return;
        String player = ffmpeg.replaceAll("ffmpeg(\\.exe)?$", "ffplay$1");
        try {
            sound = new ProcessBuilder(player, "-nodisp", "-autoexit", "-loglevel", "quiet", "-vn",
                    "-ss", Double.toString(position), clip.video().toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            StraferRecClient.LOG.warn("No sound: ffplay not found", e);
        }
    }

    private void stopSound() {
        if (sound != null) sound.destroyForcibly();
        sound = null;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        movedAt = System.currentTimeMillis();
        switch (event.key()) {
            case GLFW.GLFW_KEY_SPACE -> toggle();
            case GLFW.GLFW_KEY_LEFT -> seek(position - 5);
            case GLFW.GLFW_KEY_RIGHT -> seek(position + 5);
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, 0xFF000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        if (mouseX != lastMouseX || mouseY != lastMouseY) movedAt = System.currentTimeMillis();
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        boolean show = !video.playing || System.currentTimeMillis() - movedAt < 2500;
        for (AbstractWidget w : controls) w.visible = show;
        video.render(g, 0, 0, width, height);
        if (video.playing) {
            position = Math.min(clip.seconds, video.position());
            if (video.finished()) {
                position = clip.seconds;
                pause();
            }
        }
        if (show) {
            g.fill(0, height - 44, width, height, 0xB0000000);
            g.fill(0, 0, width, 20, 0x90000000);
            Ui.icon(g, 4, 2, 16);
            g.drawString(font, Ui.fit(font, title.getString(), width - 30), 24, 6, Ui.TEXT);
            g.drawString(font, Ui.time(position) + " / " + Ui.time(clip.seconds), 126, height - 19, Ui.TEXT);
        }
        if (ffmpeg == null) g.drawCenteredString(font, "FFmpeg is missing", width / 2, height / 2, Ui.TEXT);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        video.release();
        stopSound();
    }
}
