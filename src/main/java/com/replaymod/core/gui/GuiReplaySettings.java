package com.replaymod.core.gui;

import com.replaymod.core.ReplayMod;
import com.replaymod.core.SettingsRegistry;
import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.container.AbstractGuiScreen;
import de.johni0702.minecraft.gui.layout.CustomLayout;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import net.minecraft.client.resource.language.I18n;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strafer REC Settings: categories on the left, switches on the right. */
public class GuiReplaySettings extends AbstractGuiScreen<GuiReplaySettings> {
    private String selected;

    @SuppressWarnings("unchecked")
    public GuiReplaySettings(final net.minecraft.client.gui.screen.Screen parent, final SettingsRegistry settingsRegistry) {
        final Map<String, List<SettingsRegistry.SettingKey<?>>> categories = new LinkedHashMap<>();
        for (SettingsRegistry.SettingKey<?> key : settingsRegistry.getSettings()) {
            if (key.getDisplayString() != null) {
                categories.computeIfAbsent(key.getCategory(), c -> new ArrayList<>()).add(key);
            }
        }
        categories.put("about", new ArrayList<>());
        selected = categories.keySet().iterator().next();

        final List<GlassButton> tabs = new ArrayList<>();
        final Map<String, List<GlassButton>> pages = new LinkedHashMap<>();
        for (Map.Entry<String, List<SettingsRegistry.SettingKey<?>>> category : categories.entrySet()) {
            final String id = category.getKey();
            GlassButton tab = new GlassButton(this, () -> title(id), () -> id.equals(selected), false);
            tab.onClick(() -> selected = id);
            tabs.add(tab);

            List<GlassButton> page = new ArrayList<>();
            for (SettingsRegistry.SettingKey<?> key : category.getValue()) {
                GlassButton row;
                if (key.getDefault() instanceof Boolean) {
                    SettingsRegistry.SettingKey<Boolean> flag = (SettingsRegistry.SettingKey<Boolean>) key;
                    row = new GlassButton(this, () -> I18n.translate(flag.getDisplayString()),
                            () -> settingsRegistry.get(flag), true);
                    row.onClick(() -> {
                        settingsRegistry.set(flag, !settingsRegistry.get(flag));
                        settingsRegistry.save();
                    });
                } else if (key instanceof SettingsRegistry.MultipleChoiceSettingKey) {
                    SettingsRegistry.MultipleChoiceSettingKey<Object> choice =
                            (SettingsRegistry.MultipleChoiceSettingKey<Object>) key;
                    row = new GlassButton(this, () -> I18n.translate(choice.getDisplayString()) + ": "
                            + I18n.translate(settingsRegistry.get(choice).toString()), () -> false, false);
                    row.onClick(() -> {
                        List<Object> values = new ArrayList<>(choice.getChoices());
                        int next = (values.indexOf(settingsRegistry.get(choice)) + 1) % values.size();
                        settingsRegistry.set(choice, values.get(next));
                        settingsRegistry.save();
                    });
                } else {
                    continue;
                }
                page.add(row);
            }
            pages.put(id, page);
        }

        final GlassButton done = new GlassButton(this, () -> "Done", () -> true, false);
        done.onClick(() -> getMinecraft().openScreen(parent));
        final GlassButton reset = new GlassButton(this, () -> "Reset to Default", () -> false, false);
        reset.onClick(() -> {
            for (SettingsRegistry.SettingKey<?> key : categories.getOrDefault(selected, new ArrayList<>())) {
                SettingsRegistry.SettingKey<Object> any = (SettingsRegistry.SettingKey<Object>) key;
                settingsRegistry.set(any, any.getDefault());
            }
            settingsRegistry.save();
        });
        final GlassButton close = new GlassButton(this, () -> "X", () -> false, false);
        close.onClick(() -> getMinecraft().openScreen(parent));

        setLayout(new CustomLayout<GuiReplaySettings>() {
            @Override
            protected void layout(GuiReplaySettings container, int width, int height) {
                pos(close, width - 32, 9);
                size(close, 18, 18);
                for (int i = 0; i < tabs.size(); i++) {
                    pos(tabs.get(i), 10, 38 + i * 21);
                    size(tabs.get(i), 84, 18);
                }
                int columnWidth = (width - 118) / 2;
                for (Map.Entry<String, List<GlassButton>> page : pages.entrySet()) {
                    boolean visible = page.getKey().equals(selected);
                    int rows = Math.max(1, (height - 90) / 22);
                    for (int i = 0; i < page.getValue().size(); i++) {
                        GlassButton row = page.getValue().get(i);
                        pos(row, visible ? 106 + (i / rows) * (columnWidth + 4) : -1000,
                                visible ? 52 + (i % rows) * 22 : -1000);
                        size(row, columnWidth, 20);
                    }
                }
                pos(reset, 106, height - 30);
                size(reset, 100, 18);
                pos(done, width - 92, height - 30);
                size(done, 80, 18);
            }
        });
    }

    private static String title(String category) {
        return category.isEmpty() ? "General"
                : Character.toUpperCase(category.charAt(0)) + category.substring(1);
    }

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        if (renderInfo.layer == 0) {
            int width = size.getWidth();
            int height = size.getHeight();
            renderer.drawRect(4, 4, width - 8, height - 8, 0xb0101016);
            renderer.drawRect(4, 4, width - 8, 28, 0x40ffffff, 0x40ffffff, 0x08ffffff, 0x08ffffff);
            renderer.drawRect(4, 32, width - 8, 1, 0xffe11d48);
            renderer.drawRect(100, 34, 1, height - 40, 0x30ffffff);
            renderer.bindTexture(ReplayMod.LOGO_FAVICON);
            renderer.drawTexturedRect(9, 8, 0, 0, 22, 22, 164, 164, 164, 164);
            renderer.drawString(36, 14, 0xffffffff, "Strafer REC Settings");
            renderer.drawString(106, 39, 0xffff4d6d, title(selected));
            if ("about".equals(selected)) {
                renderer.drawString(106, 56, 0xffffffff, "Strafer REC");
                renderer.drawString(106, 70, 0xffa8a8b3, "Developer: VoidX");
                renderer.drawString(106, 84, 0xffa8a8b3, "Record, watch and render your game.");
            }
        }
        super.draw(renderer, size, renderInfo);
    }

    @Override
    protected GuiReplaySettings getThis() {
        return this;
    }
}
