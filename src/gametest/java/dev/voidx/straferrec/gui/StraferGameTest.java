package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import dev.voidx.straferrec.StraferRecClient;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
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

            click(context, "Play");
            context.waitTicks(30);
            context.takeScreenshot("05-player");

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
            click(context, "Merge");
            context.waitTicks(5);
            context.takeScreenshot("08-picker");
            click(context, "Cancel");
            click(context, "Shot");
            click(context, "Export");
            context.waitFor(mc -> Library.list().size() == 2, 6000);
            context.waitTicks(5);
            context.takeScreenshot("09-exported");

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
        }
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
