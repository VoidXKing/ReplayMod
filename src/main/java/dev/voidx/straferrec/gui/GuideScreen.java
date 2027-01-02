package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.shaders.ShaderPacks;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** How to use the mod, and where the files are. */
final class GuideScreen extends BaseScreen {
    private static final String[] TOPICS = {"Record", "Watch", "Edit", "Shaders", "Files"};

    private int topic;
    private int page;
    private int perPage;
    private List<FormattedCharSequence> lines = List.of();

    GuideScreen(Screen parent) {
        super("Guide", parent);
    }

    private static String[] text(int topic) {
        return switch (topic) {
            case 0 -> new String[]{
                    "Start and stop: F8, or the Record button in the pause menu (phones).",
                    "R opens your videos.",
                    "The video is saved when you stop. Wait for \"Video saved\".",
                    "Press Gallery (phone) or MP4 (computer) next to a video to get an MP4 file.",
                    "Settings: FPS up to 200 and size up to 1080p. Higher needs a stronger device.",
                    "A video can not be sharper than your game window, or smoother than your game's FPS.",
                    "Very long videos continue in a new file by themselves."};
            case 1 -> new String[]{
                    "Play opens the player. Space pauses.",
                    "<< and >> jump 10 seconds. Click the red line to jump anywhere.",
                    "1.0x changes speed. Loop repeats. Mute turns sound off."};
            case 2 -> new String[]{
                    "Pick a group at the bottom, then tap a button on the right. \"More\" shows the rest.",
                    "Clip: split, cut, copy, speed, reverse, freeze, join videos.",
                    "Frame: 9:16 Shorts, square, zoom, move, turn, mirror.",
                    "Color: brightness, contrast, filters.",
                    "FX: effects and transitions for the part at the red line.",
                    "Text: titles with animation, subtitles (.srt), stickers.",
                    "Audio: music, sound effects, fade.",
                    "Export makes a new video and saves it as MP4 too (phone: in your gallery).",
                    "Titles can use English letters and numbers only."};
            case 3 -> new String[]{
                    "Shader packs need the Iris and Sodium mods.",
                    "Open Shader Packs, press Download, pick one, then Apply in My shaders.",
                    "The shader changes your game, so record while it is on.",
                    "A finished video can not get a shader pack later; use Color and FX for that.",
                    "Shaders are heavy. On weak phones they may be very slow."};
            default -> new String[]{
                    "Videos: " + Library.VIDEOS.toAbsolutePath(),
                    "Your music, sounds, pictures and .srt files go in: " + Library.MEDIA.toAbsolutePath(),
                    "Screenshots and thumbnails: " + Library.SHOTS.toAbsolutePath(),
                    "Shader packs: " + ShaderPacks.FOLDER.toAbsolutePath(),
                    "The mod keeps videos as .avi. The MP4 copies are for the gallery and for sharing:",
                    "on phones in DCIM/StraferREC, on computers in strafer_rec/exports.",
                    "If a phone says no gallery access, allow Storage for your launcher in Android settings.",
                    "Some galleries can not play more than 60 fps: turn on MP4 at 60 fps max in Settings.",
                    "On a phone, open the mod folders with your launcher's file manager."};
        };
    }

    @Override
    protected void init() {
        int w = (width - 20) / TOPICS.length;
        for (int i = 0; i < TOPICS.length; i++) {
            int index = i;
            button(10 + i * w, 34, w - 2, 18, TOPICS[i], () -> {
                topic = index;
                page = 0;
                rebuildWidgets();
            }).selected(() -> topic == index);
        }
        List<FormattedCharSequence> wrapped = new ArrayList<>();
        for (String s : text(topic)) {
            wrapped.addAll(font.split(Component.literal(s), width - 24));
            wrapped.add(FormattedCharSequence.EMPTY);
        }
        lines = wrapped;
        perPage = Math.max(1, (height - 90) / 11);
        page = Math.max(0, Math.min(page, (lines.size() - 1) / perPage));
        button(10, height - 28, 22, 18, "<", () -> {
            page--;
            rebuildWidgets();
        });
        button(34, height - 28, 22, 18, ">", () -> {
            page++;
            rebuildWidgets();
        });
        if (topic == TOPICS.length - 1) {
            button(60, height - 28, 110, 18, "Copy video path",
                    () -> minecraft.keyboardHandler.setClipboard(Library.VIDEOS.toAbsolutePath().toString()));
        }
        button(width - 114, height - 28, 50, 18, "About", () -> minecraft.setScreen(new AboutScreen(this)));
        button(width - 60, height - 28, 50, 18, "Back", this::onClose);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        for (int i = 0; i < perPage && page * perPage + i < lines.size(); i++) {
            g.drawString(font, lines.get(page * perPage + i), 12, 58 + i * 11, Ui.TEXT);
        }
    }
}
