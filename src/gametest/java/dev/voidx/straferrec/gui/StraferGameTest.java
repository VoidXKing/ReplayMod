package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.engine.Capture;
import dev.voidx.straferrec.shaders.ShaderPacks;
import dev.voidx.straferrec.media.Srt;
import dev.voidx.straferrec.media.Project;
import dev.voidx.straferrec.media.Effects;
import dev.voidx.straferrec.engine.Composer;
import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import dev.voidx.straferrec.engine.Jpeg;
import dev.voidx.straferrec.media.Avi;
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
            // Changing the window size must not stop the recording.
            context.runOnClient(mc -> mc.getWindow().setWindowed(700, 400));
            context.waitTicks(40);
            context.runOnClient(mc -> check(StraferRecClient.recorder.isRecording(), "recording stopped on resize"));
            context.runOnClient(mc -> mc.getWindow().setWindowed(854, 480));
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 9, 4000);
            context.runOnClient(mc -> StraferRecClient.recorder.stop());
            context.takeScreenshot("03-saving");
            context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
            check(Library.list().size() == 1, "recording was not saved");
            checkSound(Library.list().get(0).video());
            checkPicture(Library.list().get(0).video(), 0);
            printReport();
            context.runOnClient(mc -> System.out.println("SPEED capture "
                    + StraferRecClient.recorder.captureMillis() + " ms per picture on the game thread"));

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
            tool(context, "Clip", "Split");
            expectParts(context, 2);
            tool(context, "Clip", "Copy");
            tool(context, "Clip", "Paste");
            expectParts(context, 3);
            tool(context, "Clip", "Delete");
            expectParts(context, 2);
            click(context, "Undo");
            expectParts(context, 3);
            click(context, "Redo");
            expectParts(context, 2);
            tool(context, "Clip", "Move >");
            tool(context, "Clip", "Reverse");
            tool(context, "Clip", "Forward");
            tool(context, "Clip", "Freeze 2s");
            click(context, "Undo");
            tool(context, "Clip", "Speed");
            tool(context, "Clip", "Cut");
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.waitTicks(5);
            tool(context, "Clip", "Cut to here");
            tool(context, "Clip", "Zoom +");
            tool(context, "Clip", "Zoom -");
            tool(context, "Frame", "Turn");
            tool(context, "Frame", "Reset");
            tool(context, "Frame", "Mirror");
            tool(context, "Frame", "+");
            context.waitTicks(10);
            context.takeScreenshot("06b-editor-frame");
            tool(context, "Color", "Filter");
            tool(context, "Color", "Mood");
            tool(context, "Color", "+");
            tool(context, "Color", "Use on all parts");
            context.waitTicks(10);
            context.takeScreenshot("06c-editor-color");
            tool(context, "FX", "Effect:");
            tool(context, "FX", "Transition");
            context.waitTicks(10);
            context.takeScreenshot("06d-editor-fx");
            tool(context, "Text", "Subscribe");
            tool(context, "Text", "Anim");
            context.waitTicks(30);
            context.takeScreenshot("07-editor-text");
            tool(context, "Text", "Save SRT");
            tool(context, "Audio", "Fade in");
            tool(context, "Audio", "Add SFX");
            click(context, "Game: Level up");
            tool(context, "Audio", "Add music");
            clickStartingWith(context, "Game: ");
            context.runOnClient(mc -> check(mc.screen instanceof EditorScreen e && e.project.sounds.size() == 1
                    && !e.project.music.isEmpty(), "sound was not added"));
            click(context, "Play");
            context.waitTicks(60);
            context.takeScreenshot("07b-editor-sound");
            tool(context, "Clip", "Join video");
            context.waitTicks(5);
            context.takeScreenshot("08-picker");
            click(context, "Cancel");
            tool(context, "Out", "Chapter");
            tool(context, "Out", "Copy list");
            tool(context, "Out", "Thumbnail");
            tool(context, "Out", "YouTube Shorts");
            context.waitTicks(10);
            context.takeScreenshot("08b-editor-shorts");
            click(context, "Save");
            context.waitTicks(2);
            context.takeScreenshot("08c-saved");
            click(context, "Export");
            context.takeScreenshot("09a-loading");
            context.waitFor(mc -> ExportJob.current != null && !ExportJob.current.running(), 12000);
            context.runOnClient(mc -> check(ExportJob.current.done, "export: " + ExportJob.current.error));
            context.waitTicks(5);
            context.takeScreenshot("09-exported");
            check(Library.list().size() == 2, "export not listed");
            Library.Clip exported = Library.list().get(0);
            check(exported.width < exported.height, "Shorts video is not tall");
            checkSound(exported.video());
            // Only fades may be dark.
            checkPicture(exported.video(), 6);
            checkMp4(ExportJob.current.mp4);
            checkSound(ExportJob.current.mp4);
            click(context, "Back");
            context.runOnClient(mc -> System.out.println("SPEED capture "
                    + StraferRecClient.recorder.captureMillis() + " ms per picture on the game thread"));

            click(context, "?");
            context.waitTicks(5);
            context.takeScreenshot("10-guide");
            click(context, "Files");
            context.waitTicks(5);
            context.takeScreenshot("10b-files");
            click(context, "About");
            context.waitTicks(5);
            context.takeScreenshot("10c-about");
            context.setScreen(() -> new SettingsScreen(null));
            context.waitTicks(5);
            context.takeScreenshot("11-settings");
            checkEveryOption(context);

            // Shader packs: a real search and download from Modrinth.
            context.setScreen(() -> new ShaderScreen(null));
            context.waitTicks(5);
            context.takeScreenshot("11b-shaders");
            click(context, "Download");
            context.waitFor(mc -> has(mc, "Download", 2), 1200);
            context.waitTicks(5);
            context.takeScreenshot("11c-shader-search");
            context.runOnClient(mc -> {
                int seen = 0;
                for (var child : mc.screen.children()) {
                    // The second "Download" is the first result; the first is the tab.
                    if (child instanceof AbstractWidget w && w.getMessage().getString().equals("Download") && seen++ == 1) {
                        var event = new MouseButtonEvent(w.getX() + 3, w.getY() + 3, new MouseButtonInfo(0, 0));
                        mc.screen.mouseClicked(event, false);
                        break;
                    }
                }
            });
            context.waitFor(mc -> !ShaderPacks.list().isEmpty(), 2400);
            check(ShaderPacks.isShaderPack(ShaderPacks.FOLDER.resolve(ShaderPacks.list().get(0))), "not a shader pack");
            System.out.println("SPEED shader downloaded " + ShaderPacks.list());
            click(context, "My shaders");
            context.waitTicks(5);
            context.takeScreenshot("11d-my-shaders");

            // The highest settings.
            context.setScreen(() -> null);
            context.waitTicks(30);
            context.runOnClient(mc -> {
                StraferRecClient.settings.fps = 200;
                StraferRecClient.settings.height = 1080;
                StraferRecClient.recorder.start();
            });
            context.waitFor(mc -> StraferRecClient.recorder.isRecording(), 2000);
            context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 2, 4000);
            context.runOnClient(mc -> StraferRecClient.recorder.stop());
            context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
            checkPicture(Library.list().get(0).video(), 0);
            printReport();
            context.runOnClient(mc -> {
                StraferRecClient.settings.fps = 0;
                StraferRecClient.settings.height = 0;
            });

            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            context.takeScreenshot("12-viewer-two");
            // The button next to a video makes an MP4 of it (here the 200 fps one).
            click(context, "MP4");
            context.waitFor(mc -> ExportJob.current != null && !ExportJob.current.running(), 12000);
            context.runOnClient(mc -> check(ExportJob.current.done, "mp4: " + ExportJob.current.error));
            context.waitTicks(5);
            context.takeScreenshot("12b-mp4-saved");
            checkMp4(ExportJob.current.mp4);
            context.setScreen(() -> null);

            // Devices where one way of reading gives black: the recorder must find another.
            for (int broken : new int[]{1, 2}) {
                context.waitTicks(30); // file names are made from the time
                context.runOnClient(mc -> {
                    Capture.testBroken = broken;
                    StraferRecClient.recorder.start();
                });
                context.waitFor(mc -> StraferRecClient.recorder.isRecording(), 2000);
                context.waitFor(mc -> StraferRecClient.recorder.seconds() >= 3, 4000);
                context.runOnClient(mc -> StraferRecClient.recorder.stop());
                context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
                checkPicture(Library.list().get(0).video(), 0);
                printReport();
            }

        }
    }

    /** Draws a picture with every effect, transition, text style and shape. */
    private static void checkEveryOption(ClientGameTestContext context) {
        Library.Clip clip = Library.list().stream().filter(c -> !c.name.equals("My Edit")).findFirst().orElseThrow();
        Effects.Font font = context.computeOnClient(mc -> Composer.gameFont());
        int tried = 0;
        int most = Math.max(Project.EFFECTS.length, Math.max(Project.LOOKS.length, Project.TRANSITIONS.length));
        for (int i = 0; i < most; i++) {
            Project p = new Project();
            p.segments.add(new Project.Segment(clip.video().toString(), 0, 2));
            Project.Segment second = new Project.Segment(clip.video().toString(), 2, 4);
            second.effect = i % Project.EFFECTS.length;
            second.look = i % Project.LOOKS.length;
            second.shader = i % Project.SHADERS.length;
            second.transition = i % Project.TRANSITIONS.length;
            second.rotate = i % 4;
            second.flipH = i % 2 == 0;
            second.zoom = 100 + i * 10;
            second.panX = i * 10 - 60;
            second.brightness = 10;
            second.blur = i % 3;
            p.segments.add(second);
            Project.Title t = new Project.Title();
            t.start = 2;
            t.end = 4;
            t.animation = i % Project.ANIMATIONS.length;
            t.font = i % Project.FONTS.length;
            t.color = i % Project.COLORS.length;
            t.size = 1 + i % 5;
            t.moveY = -90;
            p.titles.add(t);
            p.aspect = i % Project.ASPECTS.length;
            p.fill = i % 2 == 0;
            p.picture = clip.thumb().toString();
            p.pictureSpot = i % 9;
            p.pictureSize = 100;
            int[] size = p.size(852, 480);
            try (Composer composer = new Composer(p, size[0], size[1], font)) {
                for (double time : new double[]{0.5, 2.05, 2.2, 3.9}) {
                    composer.frame(time);
                    tried++;
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
        System.out.println("PICTURE options drawn " + tried);
        var titles = Srt.read("1\n00:00:01,000 --> 00:00:02,500\nHello\nthere\n");
        check(titles.size() == 1 && titles.get(0).text.equals("Hello there") && titles.get(0).end == 2.5, "srt read");
        check(Srt.write(titles).contains("00:00:01,000 --> 00:00:02,500"), "srt write");
        Project parts = new Project();
        parts.segments.add(new Project.Segment("x", 0, 10));
        parts.segments.get(0).reverse = true;
        check(parts.split(3) && parts.sourceTime(0, 0) > 9.9 && parts.sourceTime(1, 3) < 7.01, "reversed split");
        parts.freezeAt(5, 2);
        check(Math.abs(parts.duration() - 12) < 0.01, "freeze length");
    }

    private static boolean has(Minecraft mc, String label, int atLeast) {
        return mc.screen.children().stream().filter(c -> c instanceof AbstractWidget w
                && w.getMessage().getString().equals(label)).count() >= atLeast;
    }

    /** Opens a group of the editor, turns pages until the button shows, and clicks it. */
    private static void tool(ClientGameTestContext context, String group, String start) {
        click(context, group);
        for (int page = 0; page < 8; page++) {
            boolean there = context.computeOnClient(mc -> mc.screen.children().stream()
                    .anyMatch(c -> c instanceof AbstractWidget w && w.getMessage().getString().startsWith(start)));
            if (there) {
                clickStartingWith(context, start);
                return;
            }
            clickStartingWith(context, "More ");
        }
        throw new AssertionError("no tool " + start + " in " + group);
    }

    private static void printReport() {
        try {
            Files.readAllLines(Library.ROOT.resolve("capture-report.txt"))
                    .forEach(line -> System.out.println("SPEED report " + line));
        } catch (IOException e) {
            throw new AssertionError("no capture report", e);
        }
    }

    private static void beep(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1f)));
        context.waitTicks(10);
    }

    /** Looks at every tenth picture. */
    private static void checkPicture(Path video, int darkAllowed) {
        try (Avi.Reader reader = new Avi.Reader(video); Jpeg jpeg = new Jpeg()) {
            int dark = 0;
            for (int frame = 0; frame < reader.frames(); frame += 10) {
                int[] pixels = jpeg.decode(reader.jpeg(reader.picture(frame))).pixels;
                long sum = 0;
                for (int p : pixels) sum += p >> 8 & 255;
                if (sum / pixels.length <= 20) dark++;
            }
            check(dark <= darkAllowed, dark + " black pictures in " + video.getFileName());
            System.out.println("PICTURE " + video.getFileName() + " " + reader.width + "x" + reader.height + " frames "
                    + reader.frames() + " at " + reader.fps);
        } catch (IOException e) {
            throw new AssertionError("cannot read " + video.getFileName(), e);
        }
    }

    /** Another program must be able to play the MP4 from start to end without complaint. */
    private static void checkMp4(Path video) {
        try {
            Path log = Library.WORK.resolve("mp4-check.log");
            Ffmpeg.run(List.of("ffmpeg", "-nostdin", "-v", "error", "-i", video.toString(), "-f", "null", "-"), log);
            String complaints = Files.readString(log).strip();
            check(complaints.isEmpty(), "broken MP4: " + complaints);
            System.out.println("MP4 " + video.getFileName() + " " + Files.size(video) + " bytes");
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("MP4 cannot be played: " + video, e);
        }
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
        // Like a person, do something first: the player hides its buttons while idle.
        context.getInput().pressKey(GLFW.GLFW_KEY_LEFT_SHIFT);
        context.waitTicks(3);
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
