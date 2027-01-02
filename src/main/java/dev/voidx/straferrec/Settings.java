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
    public boolean pointer = true;
    public boolean gameSound = true;
    public boolean galleryLimit = false;   // MP4 files get 60 fps at most

    /** 0 means automatic. */
    public static final int[] FPS = {0, 15, 20, 24, 30, 48, 60, 90, 120, 144, 165, 200};
    public static final int[] HEIGHTS = {0, 144, 240, 360, 480, 720, 900, 1080};
    public String ffmpegPath = "";

    public static Settings load() {
        Settings s = null;
        try {
            if (Files.exists(FILE)) s = new GsonBuilder().create().fromJson(Files.readString(FILE), Settings.class);
        } catch (Exception e) {
            StraferRecClient.LOG.warn("Settings could not be read, using defaults", e);
        }
        if (s == null) s = new Settings();
        if (s.fps != 0) s.fps = Math.max(10, Math.min(200, s.fps));
        if (s.height != 0) s.height = Math.max(144, Math.min(1080, s.height));
        s.quality = Math.max(0, Math.min(2, s.quality));
        if (s.ffmpegPath == null || s.ffmpegPath.equals("ffmpeg")) s.ffmpegPath = "";
        return s;
    }

    /** Android launchers (Pojav, Mojo, MJ and others). */
    public static boolean phone() {
        return Files.exists(Path.of("/system/build.prop"));
    }

    public int fps() {
        return fps != 0 ? fps : phone() ? 30 : 60;
    }

    public int height() {
        return height != 0 ? height : phone() ? 480 : 720;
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
