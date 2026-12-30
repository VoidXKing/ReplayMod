package dev.voidx.straferrec;

import com.google.gson.Gson;
import dev.voidx.straferrec.media.Project;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Videos live in strafer_rec/videos as <id>.mp4 with <id>.json and <id>.png beside them. */
public final class Library {
    public static final Path ROOT = FabricLoader.getInstance().getGameDir().resolve("strafer_rec");
    public static final Path VIDEOS = ROOT.resolve("videos");
    public static final Path MEDIA = ROOT.resolve("media");
    public static final Path SHOTS = ROOT.resolve("screenshots");
    public static final Path WORK = ROOT.resolve("work");
    private static final Gson GSON = new Gson();

    public static final class Clip {
        public String id;
        public String name = "";
        public String ext = "mp4"; // recordings are "avi"; old ones may be "mp4"
        public boolean favorite;
        public boolean trashed;
        public long created;
        public double seconds;
        public int width = 854;
        public int height = 480;

        public Path video() { return VIDEOS.resolve(id + "." + ("avi".equals(ext) ? "avi" : "mp4")); }
        public Path thumb() { return VIDEOS.resolve(id + ".png"); }
        public Path meta() { return VIDEOS.resolve(id + ".json"); }
        public Path project() { return VIDEOS.resolve(id + ".edit"); }

        public long bytes() {
            try {
                return Files.size(video());
            } catch (IOException e) {
                return 0;
            }
        }
    }

    private Library() {}

    public static void folders() {
        try {
            for (Path p : new Path[]{VIDEOS, MEDIA, SHOTS, WORK}) Files.createDirectories(p);
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not create folders", e);
        }
    }

    public static String newId() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS", Locale.ROOT));
    }

    public static void save(Clip clip) {
        try {
            Files.writeString(clip.meta(), GSON.toJson(clip));
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not save {}", clip.id, e);
        }
    }

    public static List<Clip> list() {
        List<Clip> clips = new ArrayList<>();
        folders();
        try (Stream<Path> files = Files.list(VIDEOS)) {
            files.filter(p -> p.toString().endsWith(".json")).forEach(p -> {
                try {
                    Clip c = GSON.fromJson(Files.readString(p), Clip.class);
                    String file = p.getFileName().toString();
                    c.id = file.substring(0, file.length() - 5);
                    if (c.name == null) c.name = "";
                    if (Files.exists(c.video())) clips.add(c);
                } catch (Exception e) {
                    StraferRecClient.LOG.warn("Skipping {}", p, e);
                }
            });
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not list videos", e);
        }
        clips.sort(Comparator.comparingLong((Clip c) -> c.created).reversed());
        return clips;
    }

    public static boolean delete(Clip clip) {
        try {
            for (Path p : new Path[]{clip.video(), clip.thumb(), clip.meta(), clip.project()}) Files.deleteIfExists(p);
            return true;
        } catch (IOException e) {
            StraferRecClient.LOG.error("Could not delete {}", clip.id, e);
            return false;
        }
    }

    public static Project project(Clip clip) {
        try {
            if (Files.exists(clip.project())) {
                Project p = GSON.fromJson(Files.readString(clip.project()), Project.class);
                if (p != null && !p.segments.isEmpty()
                        && p.segments.stream().allMatch(s -> Files.exists(Path.of(s.file)))) return p;
            }
        } catch (Exception e) {
            StraferRecClient.LOG.warn("Project could not be read", e);
        }
        Project p = new Project();
        p.name = clip.name.isBlank() ? "My Edit" : clip.name;
        p.segments.add(new Project.Segment(clip.video().toString(), 0, clip.seconds));
        return p;
    }

    /** Files in the media folder with one of these endings. */
    public static List<Path> media(String... endings) {
        folders();
        try (Stream<Path> files = Files.list(MEDIA)) {
            return files.filter(p -> {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                for (String e : endings) if (n.endsWith(e)) return true;
                return false;
            }).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }
}
