package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import org.lwjgl.glfw.GLFW;

@SuppressWarnings("UnstableApiUsage")
public class StraferGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitTicks(20);
        context.takeScreenshot("01-title");
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(2);
            mc.options.simulationDistance().set(5);
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(mc -> StraferRecClient.recorder.start());
            context.waitFor(mc -> StraferRecClient.recorder.isRecording(), 2000);
            context.waitFor(mc -> StraferRecClient.recorder.elapsedSeconds() >= 2, 4000);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitFor(mc -> StraferRecClient.recorder.elapsedSeconds() >= 5, 4000);
            context.takeScreenshot("02-recording-third-person");
            context.runOnClient(mc -> StraferRecClient.recorder.stop());
            context.takeScreenshot("03-saving");
            context.waitFor(mc -> !StraferRecClient.recorder.isSaving(), 4000);
            check(Library.list().size() == 1, "recording was not saved");

            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            context.takeScreenshot("04-viewer");

            context.clickScreenButton("Play");
            context.waitTicks(30);
            context.takeScreenshot("05-player");

            context.clickScreenButton("Edit");
            context.waitTicks(20);
            context.takeScreenshot("06-editor");
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.waitTicks(5);
            context.clickScreenButton("Split");
            expectParts(context, 2);
            context.clickScreenButton("Copy");
            context.clickScreenButton("Paste");
            expectParts(context, 3);
            context.clickScreenButton("Delete");
            expectParts(context, 2);
            context.clickScreenButton("Undo");
            expectParts(context, 3);
            context.clickScreenButton("Redo");
            expectParts(context, 2);
            context.clickScreenButton("Speed");
            context.clickScreenButton("Filter");
            context.clickScreenButton("Trans");
            context.clickScreenButton("Effect");
            context.clickScreenButton("Volume");
            context.clickScreenButton("Cut");
            context.getInput().pressKey(GLFW.GLFW_KEY_RIGHT);
            context.waitTicks(5);
            context.clickScreenButton("Cut");
            context.clickScreenButton("Z+");
            context.clickScreenButton("Z-");
            context.clickScreenButton("Fit");
            context.clickScreenButton("Text");
            context.waitTicks(20);
            context.takeScreenshot("07-editor-text");
            context.clickScreenButton("Merge");
            context.waitTicks(5);
            context.takeScreenshot("08-picker");
            context.clickScreenButton("Cancel");
            context.clickScreenButton("Shot");
            context.clickScreenButton("Export");
            context.waitFor(mc -> Library.list().size() == 2, 6000);
            context.waitTicks(5);
            context.takeScreenshot("09-exported");

            context.clickScreenButton("?");
            context.waitTicks(5);
            context.takeScreenshot("10-help");
            context.clickScreenButton("OK");
            context.clickScreenButton("S");
            context.waitTicks(5);
            context.takeScreenshot("11-settings");

            context.setScreen(() -> new ViewerScreen(null));
            context.waitTicks(10);
            context.takeScreenshot("12-viewer-two");
            context.setScreen(() -> null);
        }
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
