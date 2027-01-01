package dev.voidx.straferrec.shaders;

import dev.voidx.straferrec.StraferRecClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/** The game's shader pack folder, and switching packs through the Iris mod. */
public final class ShaderPacks {
    public static final Path FOLDER = FabricLoader.getInstance().getGameDir().resolve("shaderpacks");

    private ShaderPacks() {}

    public static boolean irisInstalled() {
        return FabricLoader.getInstance().isModLoaded("iris");
    }

    public static List<String> list() {
        try {
            Files.createDirectories(FOLDER);
            try (Stream<Path> files = Files.list(FOLDER)) {
                return files.filter(p -> Files.isDirectory(p) || p.toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                        .map(p -> p.getFileName().toString()).sorted(String.CASE_INSENSITIVE_ORDER).toList();
            }
        } catch (IOException e) {
            StraferRecClient.LOG.warn("Shader folder not readable", e);
            return List.of();
        }
    }

    /** A zip that holds a "shaders" folder, which every shader pack does. */
    public static boolean isShaderPack(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.stream().anyMatch(e -> e.getName().startsWith("shaders/") || e.getName().contains("/shaders/"));
        } catch (IOException e) {
            return false;
        }
    }

    /** The pack Iris is drawing with, or "" when shaders are off or Iris is missing. */
    public static String active() {
        if (!irisInstalled()) return "";
        try {
            Object config = config();
            boolean on = (boolean) config.getClass().getMethod("areShadersEnabled").invoke(config);
            Object name = config.getClass().getMethod("getShaderPackName").invoke(config);
            return on ? (String) ((java.util.Optional<?>) name).orElse(null) : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    /** Switches the game to this pack; null turns shaders off. False when Iris did not take it. */
    public static boolean apply(String pack) {
        if (!irisInstalled()) return false;
        try {
            Object config = config();
            if (pack != null) config.getClass().getMethod("setShaderPackName", String.class).invoke(config, pack);
            config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, pack != null);
            config.getClass().getMethod("save").invoke(config);
            Class.forName("net.irisshaders.iris.Iris").getMethod("reload").invoke(null);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            StraferRecClient.LOG.error("Iris did not switch the shader", e);
            return false;
        }
    }

    private static Object config() throws ReflectiveOperationException {
        return Class.forName("net.irisshaders.iris.Iris").getMethod("getIrisConfig").invoke(null);
    }
}
