package dev.voidx.straferrec.shaders;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.IntConsumer;

/** Finds and downloads shader packs from Modrinth. Only shader packs. Plain Java; blocks. */
public final class Modrinth {
    private static final String API = "https://api.modrinth.com/v2/";
    private static final String FILES = "cdn.modrinth.com";

    public record Pack(String id, String title, String author, long downloads) {}

    public record Page(List<Pack> packs, int total) {}

    private Modrinth() {}

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setRequestProperty("User-Agent", "VoidXKing/StraferREC (Minecraft mod)");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        int code = c.getResponseCode();
        if (code != 200) throw new IOException("Modrinth answered " + code);
        return c;
    }

    private static JsonElement json(String url) throws IOException {
        try (InputStream in = open(url).getInputStream()) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new IOException("Unexpected answer from Modrinth", e);
        }
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    public static Page search(String words, int offset, int limit) throws IOException {
        JsonObject answer = json(API + "search?query=" + encode(words) + "&index=" + (words.isBlank() ? "downloads" : "relevance")
                + "&offset=" + offset + "&limit=" + limit + "&facets=" + encode("[[\"project_type:shader\"]]"))
                .getAsJsonObject();
        List<Pack> packs = new ArrayList<>();
        for (JsonElement e : answer.getAsJsonArray("hits")) {
            JsonObject o = e.getAsJsonObject();
            packs.add(new Pack(o.get("project_id").getAsString(), o.get("title").getAsString(),
                    o.get("author").getAsString(), o.get("downloads").getAsLong()));
        }
        return new Page(packs, answer.get("total_hits").getAsInt());
    }

    /** Downloads the newest version for Iris into the folder and returns the file. */
    public static Path download(Pack pack, String game, Path folder, IntConsumer percent) throws IOException {
        String base = API + "project/" + encode(pack.id()) + "/version?loaders=" + encode("[\"iris\"]");
        JsonArray versions = json(base + "&game_versions=" + encode("[\"" + game + "\"]")).getAsJsonArray();
        // Many packs do not list every game version although they work.
        if (versions.isEmpty()) versions = json(base).getAsJsonArray();
        if (versions.isEmpty()) throw new IOException("This pack has no version for Iris");
        JsonArray files = versions.get(0).getAsJsonObject().getAsJsonArray("files");
        JsonObject file = files.get(0).getAsJsonObject();
        for (JsonElement e : files) {
            if (e.getAsJsonObject().get("primary").getAsBoolean()) file = e.getAsJsonObject();
        }
        String url = file.get("url").getAsString();
        String name = file.get("filename").getAsString().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!FILES.equals(URI.create(url).getHost()) || !url.startsWith("https://") || !name.endsWith(".zip")) {
            throw new IOException("Not a shader pack file");
        }
        long size = Math.max(1, file.get("size").getAsLong());
        String expected = file.getAsJsonObject("hashes").get("sha1").getAsString();

        Files.createDirectories(folder);
        Path part = folder.resolve(name + ".part");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = open(url).getInputStream(); var out = Files.newOutputStream(part)) {
                byte[] block = new byte[65536];
                long done = 0;
                for (int read; (read = in.read(block)) > 0; ) {
                    out.write(block, 0, read);
                    digest.update(block, 0, read);
                    done += read;
                    percent.accept((int) Math.min(99, done * 100 / size));
                }
            }
            if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expected)) {
                throw new IOException("Download was damaged, try again");
            }
            Path target = folder.resolve(name);
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        } finally {
            Files.deleteIfExists(part);
        }
    }
}
