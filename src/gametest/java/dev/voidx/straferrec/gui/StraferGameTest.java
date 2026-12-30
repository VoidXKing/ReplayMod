package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.media.Ffmpeg;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

@SuppressWarnings("UnstableApiUsage")
public class StraferGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitTicks(20);
        context.takeScreenshot("01-title");
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(2);
            mc.options.simulationDistance().set(5);
            for (SoundSource source : SoundSource.values()) mc.options.getSoundSourceOptionInstance(source).set(1.0);
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(mc -> StraferRecClient.recorder.start());
            context.waitFor(mc -> StraferRecClient.recorder.isRecording(), 2000);
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 2, 4000);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 5, 4000);
            context.takeScreenshot("02-recording-third-person");
            beep(context);
            context.setScreen(() -> new InventoryScreen(Minecraft.getInstance().player));
            context.getInput().setCursorPos(300, 200);
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 7, 4000);
            context.setScreen(() -> null);
            beep(context);
            context.runOnClient(mc -> mc.getWindow().setWindowed(700, 400));
            context.waitFor(mc -> StraferRecClient.recorder.isPaused(), 400);
            context.takeScreenshot("02b-paused");
            context.runOnClient(mc -> mc.getWindow().setWindowed(854, 480));
            context.waitFor(mc -> !StraferRecClient.recorder.isPaused(), 400);
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 9, 4000);
            context.runOnClient(mc -> StraferRecClient.recorder.stop());
            context.takeScreenshot("03-saving");
            context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
            check(Library.list().size() == 1, "recording was not saved");
            checkSound(Library.list().get(0).video());

            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            context.takeScreenshot("04-viewer");

            click(context, "Play");
            context.waitTicks(30);
            context.takeScreenshot("05-player");
            click(context, ">>");
            click(context, "1.0x");
            click(context, "Loop");
            click(context, "Mute");
            click(context, "Mute");

            click(context, "Edit");
            context.waitTicks(20);
            context.takeScreenshot("06-editor");
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.waitTicks(5);
            click(context, "Split");
            expectParts(context, 2);
            click(context, "Copy");
            click(context, "Paste");
            expectParts(context, 3);
            click(context, "Delete");
            expectParts(context, 2);
            click(context, "Undo");
            expectParts(context, 3);
            click(context, "Redo");
            expectParts(context, 2);
            click(context, "Speed");
            click(context, "Filter");
            click(context, "Trans");
            click(context, "Effect");
            click(context, "Volume");
            click(context, "Cut");
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.waitTicks(5);
            click(context, "Cut");
            click(context, "Z+");
            click(context, "Z-");
            click(context, "Fit");
            click(context, "Text");
            context.waitTicks(20);
            context.takeScreenshot("07-editor-text");
            click(context, "Shader");
            click(context, "SFX");
            click(context, "Add SFX");
            click(context, "Game: Level up");
            click(context, "Add music");
            context.runOnClient(mc -> {
                for (var child : mc.screen.children()) {
                    if (child instanceof AbstractWidget w) System.out.println("MUSIC " + w.getMessage().getString());
                }
            });
            clickStartingWith(context, "Game: ");
            context.runOnClient(mc -> check(mc.screen instanceof EditorScreen e && e.project.sounds.size() == 1
                    && !e.project.music.isEmpty(), "sound was not added"));
            click(context, "Play");
            context.waitTicks(60);
            context.takeScreenshot("07b-editor-sound");
            click(context, "Stop");
            click(context, "Text");
            click(context, "Merge");
            context.waitTicks(5);
            context.takeScreenshot("08-picker");
            click(context, "Cancel");
            click(context, "Shot");
            click(context, "Export");
            context.waitFor(mc -> Library.list().size() == 2, 6000);
            context.waitTicks(5);
            context.takeScreenshot("09-exported");
            checkSound(Library.list().get(0).video());

            click(context, "?");
            context.waitTicks(5);
            context.takeScreenshot("10-help");
            click(context, "OK");
            click(context, "S");
            context.waitTicks(5);
            context.takeScreenshot("11-settings");

            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            context.takeScreenshot("12-viewer-two");
            context.setScreen(() -> null);

            // Phones have no FFmpeg: record and play must still work.
            context.runOnClient(mc -> {
                StraferRecClient.settings.ffmpegPath = "none";
                StraferRecClient.recorder.start();
            });
            context.waitFor(mc -> StraferRecClient.recorder.isRecording(), 2000);
            beep(context);
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 3, 4000);
            context.runOnClient(mc -> StraferRecClient.recorder.stop());
            context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
            check(Library.list().size() == 3 && Library.list().get(0).ext.equals("avi"), "light video was not saved");
            checkSound(Library.list().get(0).video());
            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            click(context, "Play");
            context.waitFor(mc -> mc.screen instanceof PlayerScreen p && p.position > 0.5, 400);
            context.takeScreenshot("13-light-player");
            context.setScreen(() -> null);
        }
    }

    private static void beep(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1f)));
        context.waitTicks(10);
    }

    /** The file must have a sound track that is not silent. */
    private static void checkSound(Path video) {
        try {
            Path log = Library.WORK.resolve("volume.log");
            Ffmpeg.run(List.of("ffmpeg", "-nostdin", "-i", video.toString(), "-vn", "-af", "volumedetect",
                    "-f", "null", "-"), log);
            var found = Pattern.compile("max_volume: (-?[0-9.]+) dB").matcher(Files.readString(log));
            check(found.find() && Double.parseDouble(found.group(1)) > -50, "silent: " + video.getFileName());
            System.out.println("SOUND " + video.getFileName() + " max " + found.group(1) + " dB");
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("no sound track in " + video.getFileName(), e);
        }
    }

    private static void clickStartingWith(ClientGameTestContext context, String start) {
        String label = context.computeOnClient(mc -> mc.screen.children().stream()
                .filter(c -> c instanceof AbstractWidget w && w.getMessage().getString().startsWith(start))
                .map(c -> ((AbstractWidget) c).getMessage().getString()).findFirst().orElse(start));
        click(context, label);
    }

    /** A real mouse click on the button with this text. */
    private static void click(ClientGameTestContext context, String label) {
        context.waitTicks(2);
        context.runOnClient(mc -> {
            for (var child : mc.screen.children()) {
                if (child instanceof AbstractWidget w && w.visible && w.getMessage().getString().equals(label)) {
                    var event = new MouseButtonEvent(w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0,
                            new MouseButtonInfo(0, 0));
                    mc.screen.mouseClicked(event, false);
                    if (mc.screen != null) mc.screen.mouseReleased(event);
                    return;
                }
            }
            throw new AssertionError("no button " + label + " in " + mc.screen.getClass().getSimpleName());
        });
        context.waitTicks(2);
    }

    private static void expectParts(ClientGameTestContext context, int parts) {
        context.waitTicks(2);
        context.runOnClient(mc -> check(mc.screen instanceof EditorScreen e && e.project.segments.size() == parts,
                "expected " + parts + " parts"));
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
