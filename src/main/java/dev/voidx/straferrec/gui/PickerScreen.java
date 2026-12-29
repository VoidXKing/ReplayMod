package dev.voidx.straferrec.gui;

import dev.voidx.straferrec.Library;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Choose a video, sound or picture. */
final class PickerScreen extends BaseScreen {
    static final class Item {
        final String name;
        final String path;

        Item(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final Supplier source;
    private final Consumer<Item> chosen;
    private int page;

    interface Supplier {
        List<Item> get();
    }

    PickerScreen(Screen parent, String heading, Supplier source, Consumer<Item> chosen) {
        super(heading, parent);
        this.source = source;
        this.chosen = chosen;
    }

    @Override
    protected void init() {
        items.clear();
        items.addAll(source.get());
        int perPage = Math.max(1, (height - 76) / 22);
        page = Math.max(0, Math.min(page, (items.size() - 1) / perPage));
        for (int i = 0; i < perPage && page * perPage + i < items.size(); i++) {
            Item item = items.get(page * perPage + i);
            button(20, 38 + i * 22, width - 40, 20, item.name, () -> {
                chosen.accept(item);
                onClose();
            });
        }
        button(12, height - 30, 24, 20, "<", () -> {
            page--;
            rebuildWidgets();
        });
        button(40, height - 30, 24, 20, ">", () -> {
            page++;
            rebuildWidgets();
        });
        button(70, height - 30, 110, 20, "Open media folder", () -> {
            Library.folders();
            Util.getPlatform().openPath(Library.MEDIA);
        });
        button(184, height - 30, 60, 20, "Refresh", this::rebuildWidgets);
        button(width - 72, height - 30, 60, 20, "Cancel", this::onClose);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        if (items.isEmpty()) {
            g.drawCenteredString(font, "Nothing here yet. Copy files into the media folder.", width / 2, 60, Ui.MUTED);
        }
    }
}
