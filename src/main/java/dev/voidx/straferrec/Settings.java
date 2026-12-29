package dev.voidx.straferrec;

import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Settings {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("strafer_rec.json");

    public int fps = 30;
    public int height = 0;      // 0 = window size
    public int quality = 1;
    public boolean countdown = false;
    public boolean indicator = false;
    public boolean autoRecord = false;
    public String ffmpegPath = "";

    public static Settings load() {
        Settings s = null;
        try {
            if (Files.exists(FILE)) s = new GsonBuilder().create().fromJson(Files.readString(FILE), Settings.class);
        } catch (Exception e) {
            StraferRecClient.LOG.warn("Settings could not be read, using defaults", e);
        }
        if (s == null) s = new Settings();
        if (s.fps != 60) s.fps = 30;
        if (s.height != 720 && s.height != 1080) s.height = 0;
        s.quality = Math.max(0, Math.min(2, s.quality));
        if (s.ffmpegPath == null || s.ffmpegPath.equals("ffmpeg")) s.ffmpegPath = "";
        return s;
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(this));
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not save settings", e);
        }
    }
}
