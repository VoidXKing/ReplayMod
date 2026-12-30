package dev.voidx.straferrec;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidx.straferrec.gui.GButton;
import dev.voidx.straferrec.gui.Ui;
import dev.voidx.straferrec.gui.ViewerScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StraferRecClient implements ClientModInitializer {
    public static final String MOD_ID = "strafer_rec";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    public static Settings settings;
    public static Recorder recorder;
    public static GameAudio audio;

    private boolean openRequested;
    private boolean autoStart;

    @Override
    public void onInitializeClient() {
        settings = Settings.load();
        recorder = new Recorder();
        audio = new GameAudio();
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> client.getSoundManager().addListener(audio));
        Library.folders();

        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        KeyMapping open = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.strafer_rec.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, category));
        KeyMapping record = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.strafer_rec.record", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F8, category));

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "status"),
                (g, delta) -> Ui.status(g, recorder));

        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            boolean title = screen instanceof TitleScreen;
            if (!title && !(screen instanceof PauseScreen)) return;
            var widgets = Screens.getButtons(screen);
            if (widgets.size() < 3) return;
            int x = 6;
            int y = 6;
            if (!title) {
                int bottom = 0;
                for (AbstractWidget w : widgets) bottom = Math.max(bottom, w.getY() + w.getHeight());
                x = width / 2 - 102;
                y = Math.min(bottom + 4, height - 22);
            }
            widgets.add(GButton.of(x, y, title ? 120 : 126, 20, "Video Viewer",
                    () -> client.setScreen(new ViewerScreen(screen))).withIcon());
            // Phones have no F8 key, so the pause menu can record too.
            if (!title) {
                widgets.add(new GButton(x + 128, y, 76, 20, () -> recorder.isBusy() ? "Stop REC" : "Record", () -> {
                    recorder.toggle();
                    client.setScreen(null);
                }));
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            audio.tick();
            while (open.consumeClick()) openRequested = true;
            while (record.consumeClick()) recorder.toggle();
            if (openRequested) {
                openRequested = false;
                client.setScreen(new ViewerScreen(null));
            }
            if (autoStart && client.level != null && client.player != null) {
                autoStart = false;
                recorder.start();
            }
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> autoStart = settings.autoRecord));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> {
                    autoStart = false;
                    recorder.stop();
                }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> recorder.shutdown());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommandManager.literal("strafer")
                        .then(ClientCommandManager.literal("gui").executes(c -> {
                            openRequested = true;
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("record").executes(c -> {
                            recorder.toggle();
                            return 1;
                        }))));
    }
}
