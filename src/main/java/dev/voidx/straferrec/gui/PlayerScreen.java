package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.Avi;
import dev.voidx.straferrec.media.Ffmpeg;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** A normal media player: seek, skip, previous/next, speed, loop and volume. */
final class PlayerScreen extends BaseScreen {
    private static final double[] SPEEDS = {0.5, 1, 1.5, 2};
    private static double volume = 1;
    private static boolean muted;
    private static boolean loop;

    private final Library.Clip clip;
    private final VideoSurface video = new VideoSurface();
    private final List<AbstractWidget> controls = new ArrayList<>();
    private String ffmpeg;
    private AudioPlayer sound;
    private boolean hasSound;
    private boolean loaded;
    private boolean pinned = true;
    private double speed = 1;
    double position;
    private long movedAt = System.currentTimeMillis();
    private double lastMouseX;
    private double lastMouseY;

    PlayerScreen(Screen parent, Library.Clip clip) {
        super(ViewerScreen.name(clip), parent);
        this.clip = clip;
    }

    @Override
    protected void init() {
        boolean first = !loaded;
        if (first) {
            loaded = true;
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
        int y = height - 22;
        add(new SeekBar(48, height - 36, width - 96,
                () -> position / Math.max(0.1, clip.seconds), p -> seek(p * clip.seconds)));
        add(button(8, y, 20, 18, "|<", () -> neighbour(-1)));
        add(button(30, y, 22, 18, "<<", () -> seek(position - 10)));
        add(button(54, y, 34, 18, () -> video.playing ? "Pause" : "Play", this::toggle));
        add(button(90, y, 28, 18, "Stop", () -> {
            pause();
            seek(0);
        }));
        add(button(120, y, 22, 18, ">>", () -> seek(position + 10)));
        add(button(144, y, 20, 18, ">|", () -> neighbour(1)));
        add(button(168, y, 30, 18, () -> speed + "x", this::nextSpeed));
        add(button(200, y, 30, 18, "Loop", () -> loop = !loop).selected(() -> loop));
        add(button(232, y, 30, 18, "Mute", () -> muted = !muted).selected(() -> muted));
        add(new SeekBar(266, y + 4, width - 356, () -> muted ? 0 : volume, v -> {
            volume = v;
            muted = false;
        }));
        add(button(width - 86, y, 36, 18, "Edit", this::edit));
        add(button(width - 46, y, 38, 18, "Back", this::onClose));
        if (first) play();
    }

    private void add(AbstractWidget widget) {
        if (widget instanceof SeekBar bar) addRenderableWidget(bar);
        controls.add(widget);
    }

    private void edit() {
        if (ffmpeg == null) {
            StraferRecClient.recorder.say("Editing needs FFmpeg (PC only)");
            return;
        }
        pause();
        minecraft.setScreen(new EditorScreen(parent, clip));
    }

    private void neighbour(int step) {
        List<Library.Clip> clips = new ArrayList<>(Library.list());
        clips.removeIf(c -> c.trashed);
        for (int i = 0; i < clips.size(); i++) {
            if (clips.get(i).id.equals(clip.id)) {
                minecraft.setScreen(new PlayerScreen(parent, clips.get(Math.floorMod(i + step, clips.size()))));
                return;
            }
        }
    }

    private void nextSpeed() {
        for (int i = 0; i < SPEEDS.length; i++) {
            if (SPEEDS[i] == speed) {
                speed = SPEEDS[(i + 1) % SPEEDS.length];
                break;
            }
        }
        seek(position);
    }

    private void play() {
        if (position >= clip.seconds - 0.1) position = 0;
        video.open(ffmpeg, clip.video(), position, speed, 0, 0);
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
        video.open(ffmpeg, clip.video(), position, speed, 0, 0);
        video.playing = playing;
        if (playing) startSound();
    }

    private void startSound() {
        stopSound();
        if (ffmpeg != null) {
            if (hasSound) sound = AudioPlayer.ffmpeg(ffmpeg, clip.video().toString(), position, speed);
            return;
        }
        Avi.Reader avi = video.light();
        if (avi == null || !avi.hasAudio()) return;
        try {
            sound = new AudioPlayer(avi.audio(position), null).pitch(speed);
        } catch (IOException e) {
            StraferRecClient.LOG.warn("No sound", e);
        }
    }

    private void stopSound() {
        if (sound != null) sound.close();
        sound = null;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        movedAt = System.currentTimeMillis();
        switch (event.key()) {
            case GLFW.GLFW_KEY_SPACE -> toggle();
            case GLFW.GLFW_KEY_LEFT -> seek(position - 5);
            case GLFW.GLFW_KEY_RIGHT -> seek(position + 5);
            case GLFW.GLFW_KEY_UP -> volume = Math.min(1, volume + 0.1);
            case GLFW.GLFW_KEY_DOWN -> volume = Math.max(0, volume - 0.1);
            case GLFW.GLFW_KEY_M -> muted = !muted;
            case GLFW.GLFW_KEY_L -> loop = !loop;
            case GLFW.GLFW_KEY_F -> pinned = !pinned;
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        movedAt = System.currentTimeMillis();
        // Click on the picture pauses, like other players.
        if (event.y() > 20 && event.y() < height - 44) toggle();
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        volume = Math.max(0, Math.min(1, volume + vertical * 0.05));
        movedAt = System.currentTimeMillis();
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
        boolean show = !video.playing || (pinned && System.currentTimeMillis() - movedAt < 2500);
        for (AbstractWidget w : controls) w.visible = show;
        video.render(g, 0, 0, width, height);
        if (video.playing) {
            position = Math.min(clip.seconds, video.position());
            if (sound != null) sound.update(muted ? 0 : (float) volume);
            if (video.finished()) {
                if (loop) {
                    position = 0;
                    play();
                } else {
                    position = clip.seconds;
                    pause();
                }
            }
        }
        if (show) {
            g.fill(0, height - 44, width, height, 0xC0000000);
            g.fill(0, 0, width, 20, 0x90000000);
            Ui.icon(g, 4, 2, 16);
            g.drawString(font, Ui.fit(font, title.getString(), width - 30), 24, 6, Ui.TEXT);
            g.drawString(font, Ui.time(position).substring(0, 5), 10, height - 35, Ui.TEXT);
            g.drawString(font, Ui.time(clip.seconds).substring(0, 5), width - 40, height - 35, Ui.TEXT);
        }
        String note = StraferRecClient.recorder.message();
        if (!note.isEmpty()) g.drawCenteredString(font, note, width / 2, 26, Ui.TEXT);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        video.release();
        stopSound();
    }
}
