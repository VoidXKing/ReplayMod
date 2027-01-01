package dev.voidx.straferrec.media;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Subtitle files. Plain Java. */
public final class Srt {
    private static final Pattern TIMES = Pattern.compile(
            "(\\d+):(\\d\\d):(\\d\\d)[,.](\\d{3})\\s*-->\\s*(\\d+):(\\d\\d):(\\d\\d)[,.](\\d{3})");

    private Srt() {}

    public static List<Project.Title> read(String text) {
        List<Project.Title> titles = new ArrayList<>();
        for (String block : text.replace("\r", "").split("\n\\s*\n")) {
            Matcher m = TIMES.matcher(block);
            if (!m.find()) continue;
            String words = block.substring(m.end()).replaceAll("<[^>]*>", "").strip().replace('\n', ' ');
            if (words.isEmpty()) continue;
            Project.Title t = new Project.Title();
            t.text = words;
            t.start = time(m, 1);
            t.end = time(m, 5);
            t.size = 1;
            titles.add(t);
        }
        return titles;
    }

    private static double time(Matcher m, int from) {
        return Integer.parseInt(m.group(from)) * 3600 + Integer.parseInt(m.group(from + 1)) * 60
                + Integer.parseInt(m.group(from + 2)) + Integer.parseInt(m.group(from + 3)) / 1000.0;
    }

    public static String write(List<Project.Title> titles) {
        StringBuilder out = new StringBuilder();
        int n = 1;
        for (Project.Title t : titles.stream().sorted(Comparator.comparingDouble(x -> x.start)).toList()) {
            out.append(n++).append('\n').append(stamp(t.start)).append(" --> ").append(stamp(t.end)).append('\n')
                    .append(t.text).append("\n\n");
        }
        return out.toString();
    }

    private static String stamp(double seconds) {
        long ms = Math.round(seconds * 1000);
        return String.format("%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }
}
