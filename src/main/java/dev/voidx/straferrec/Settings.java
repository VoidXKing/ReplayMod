package dev.voidx.straferrec;

import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Settings {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("strafer_rec.json");

    public int fps = 0;         // 0 = automatic
    public int height = 0;      // 0 = automatic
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
        if (s.fps != 20 && s.fps != 30) s.fps = 0;
        if (s.height != 360 && s.height != 480 && s.height != 720) s.height = 0;
        s.quality = Math.max(0, Math.min(2, s.quality));
        if (s.ffmpegPath == null || s.ffmpegPath.equals("ffmpeg")) s.ffmpegPath = "";
        return s;
    }

    /** Android launchers (Pojav, Mojo, MJ and others). */
    public static boolean phone() {
        return Files.exists(Path.of("/system/build.prop"));
    }

    public int fps() {
        return fps != 0 ? fps : phone() ? 20 : 30;
    }

    public int height() {
        return height != 0 ? height : phone() ? 360 : 480;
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
