package dev.voidx.straferrec.gui;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

final class PromptScreen extends BaseScreen {
    private String value;
    private final Consumer<String> done;

    PromptScreen(Screen parent, String heading, String value, Consumer<String> done) {
        super(heading, parent);
        this.value = value;
        this.done = done;
    }

    @Override
    protected void init() {
        EditBox box = new EditBox(font, width / 2 - 100, height / 2 - 20, 200, 18, Component.literal("Name"));
        box.setMaxLength(60);
        box.setValue(value);
        box.setResponder(v -> value = v);
        addRenderableWidget(box);
        setInitialFocus(box);
        button(width / 2 - 102, height / 2 + 8, 100, 20, "Save", () -> {
            done.accept(value.trim());
            onClose();
        });
        button(width / 2 + 2, height / 2 + 8, 100, 20, "Cancel", this::onClose);
    }
}
