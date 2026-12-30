package dev.voidx.straferrec.media;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds and runs FFmpeg. Plain Java. */
public final class Ffmpeg {
    private static final Pattern DURATION = Pattern.compile("Duration: (\\d+):(\\d+):(\\d+(?:\\.\\d+)?)");

    public static final class Info {
        public final double seconds;
        public final boolean audio;

        Info(double seconds, boolean audio) {
            this.seconds = seconds;
            this.audio = audio;
        }
    }

    private Ffmpeg() {}

    /** Uses the configured path, else looks where winget installs FFmpeg. */
    public static String locate(String configured) {
        if ("none".equals(configured)) return null; // light mode on purpose
        if (configured != null && !configured.isBlank() && works(configured)) return configured;
        if (works("ffmpeg")) return "ffmpeg";
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) {
            Path link = Path.of(local, "Microsoft", "WinGet", "Links", "ffmpeg.exe");
            if (Files.exists(link) && works(link.toString())) return link.toString();
        }
        return null;
    }

    public static boolean works(String ffmpeg) {
        try {
            Process p = new ProcessBuilder(ffmpeg, "-version").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static Info probe(String ffmpeg, Path file) throws IOException {
        Process p = new ProcessBuilder(ffmpeg, "-hide_banner", "-i", file.toString())
                .redirectErrorStream(true).start();
        double seconds = -1;
        boolean audio = false;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                Matcher m = DURATION.matcher(line);
                if (m.find()) {
                    seconds = Integer.parseInt(m.group(1)) * 3600 + Integer.parseInt(m.group(2)) * 60
                            + Double.parseDouble(m.group(3));
                }
                if (line.contains("Stream #") && line.contains("Audio:")) audio = true;
            }
        }
        if (seconds < 0) throw new IOException("Not a video or audio file: " + file.getFileName());
        return new Info(seconds, audio);
    }

    public static void run(List<String> command, Path log) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            int code = p.waitFor();
            if (code != 0) throw new IOException("FFmpeg failed (" + code + "), see " + log.getFileName());
        } finally {
            if (p.isAlive()) p.destroyForcibly();
        }
    }

    /** Turns any video FFmpeg understands into the AVI the mod plays and edits. */
    public static void toAvi(String ffmpeg, Path input, Path avi, Path log) throws IOException, InterruptedException {
        run(new ArrayList<>(List.of(ffmpeg, "-y", "-nostdin", "-i", input.toString(),
                "-vf", "scale=-2:'min(720,ih)',fps=30", "-c:v", "mjpeg", "-q:v", "5", "-pix_fmt", "yuvj420p",
                "-c:a", "pcm_s16le", "-ar", "48000", "-ac", "2", avi.toString())), log);
    }

    /** MP4 copy for sharing. */
    public static void toMp4(String ffmpeg, Path input, Path mp4, Path log) throws IOException, InterruptedException {
        run(new ArrayList<>(List.of(ffmpeg, "-y", "-nostdin", "-i", input.toString(), "-c:v", "libx264",
                "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k",
                mp4.toString())), log);
    }
}
