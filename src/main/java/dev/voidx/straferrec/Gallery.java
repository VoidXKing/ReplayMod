package dev.voidx.straferrec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Where finished MP4 videos go: the gallery on a phone, the exports folder on a computer. */
public final class Gallery {
    private Gallery() {}

    /** The phone folder that accepted the file, or the mod's own exports folder. */
    private static Path folder() throws IOException {
        if (Settings.phone()) {
            String storage = System.getenv("EXTERNAL_STORAGE");
            for (String base : new String[]{"/storage/emulated/0", storage == null ? "/sdcard" : storage}) {
                for (String name : new String[]{"DCIM", "Movies", "Download"}) {
                    Path parent = Path.of(base, name);
                    if (!Files.isDirectory(parent)) continue;
                    try {
                        Path folder = Files.createDirectories(parent.resolve("StraferREC"));
                        Path probe = folder.resolve("check_" + System.nanoTime() + ".mp4");
                        Files.write(probe, new byte[1]);
                        Files.delete(probe);
                        return folder;
                    } catch (IOException | SecurityException e) {
                        StraferRecClient.LOG.warn("Cannot write to {}: {}", parent, e.toString());
                    }
                }
            }
        }
        return Files.createDirectories(Library.ROOT.resolve("exports"));
    }

    /** Moves a finished MP4 to its place and returns where it ended up. */
    public static Path publish(Path finished, String id) throws IOException {
        Path folder = folder();
        Path target = folder.resolve("StraferREC_" + id + ".mp4");
        for (int n = 2; Files.exists(target); n++) target = folder.resolve("StraferREC_" + id + "_" + n + ".mp4");
        try {
            Files.copy(finished, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
        Files.delete(finished);
        return target;
    }

    /** A short text that tells the player where to look. */
    public static String describe(Path file) {
        if (file.startsWith(Library.ROOT)) {
            return Settings.phone()
                    ? "No gallery access: allow Storage for your launcher. Saved in strafer_rec/exports"
                    : "Saved in strafer_rec/exports";
        }
        return "In your gallery, album StraferREC (" + file.getParent().getParent().getFileName() + ")";
    }
}
