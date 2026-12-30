package dev.voidx.straferrec.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Turns a Project into one MP4 with FFmpeg. sourceWidth/Height are used for "original size". */
public final class Exporter {
    private Exporter() {}

    public static void export(String ffmpeg, Project p, int sourceWidth, int sourceHeight, Path work, Path output)
            throws IOException, InterruptedException {
        if (p.segments.isEmpty()) throw new IOException("Nothing to export");
        Files.createDirectories(work);
        int height = p.height == 0 ? sourceHeight : p.height;
        int width = p.height == 0 ? sourceWidth : p.height * 16 / 9;
        width -= width % 2;
        height -= height % 2;
        double total = p.duration();

        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-nostdin"));
        StringBuilder graph = new StringBuilder();
        int input = 0;
        StringBuilder joined = new StringBuilder();
        // Videos can carry their own sound (imported ones do).
        Map<String, Boolean> hasSound = new HashMap<>();
        for (Project.Segment s : p.segments) {
            if (!hasSound.containsKey(s.file)) hasSound.put(s.file, Ffmpeg.probe(ffmpeg, Path.of(s.file)).audio);
        }
        boolean ownSound = hasSound.containsValue(true);
        for (Project.Segment s : p.segments) {
            cmd.addAll(List.of("-ss", Filters.number(s.in), "-t", Filters.number(s.out - s.in), "-i", s.file));
            graph.append('[').append(input).append(":v]setpts=(PTS-STARTPTS)/").append(Filters.number(s.speed))
                    .append(Filters.look(s.look)).append(Filters.shader(s.shader, input))
                    .append(",scale=").append(width).append(':').append(height)
                    .append(":force_original_aspect_ratio=decrease,pad=").append(width).append(':').append(height)
                    .append(":(ow-iw)/2:(oh-ih)/2,fps=").append(p.fps).append(",setsar=1");
            if (s.opacity < 100) {
                String o = Filters.number(s.opacity / 100.0);
                graph.append(",format=rgb24,colorchannelmixer=rr=").append(o).append(":gg=").append(o).append(":bb=").append(o);
            }
            if (s.blur > 0) graph.append(",tmix=frames=").append(s.blur + 1);
            double length = s.length();
            if (s.transition == 1 && length > 1) {
                graph.append(",fade=t=in:st=0:d=0.4,fade=t=out:st=").append(Filters.number(length - 0.4)).append(":d=0.4");
            }
            // Pad and trim so every part has exactly its timeline length.
            graph.append(",tpad=stop_mode=clone:stop_duration=1,trim=duration=").append(Filters.number(length))
                    .append(",setpts=PTS-STARTPTS[v").append(input).append("];");
            joined.append("[v").append(input).append(']');
            if (ownSound) {
                clipSound(graph, s, input, hasSound.get(s.file));
                joined.append("[a").append(input).append(']');
            }
            input++;
        }
        graph.append(joined).append("concat=n=").append(p.segments.size()).append(ownSound ? ":v=1:a=1[video0][own]" : ":v=1:a=0[video0]");
        String video = "video0";
        int layer = 0;

        for (Project.Title t : p.titles) {
            if (t.text.isBlank()) continue;
            Path png = work.resolve("title" + layer + ".png");
            TitleImage.write(t, width, height, png);
            cmd.addAll(List.of("-i", png.toString()));
            String next = "video" + ++layer;
            graph.append(";[").append(video).append("][").append(input++).append(":v]overlay=0:0:enable='between(t,")
                    .append(Filters.number(t.start)).append(',').append(Filters.number(t.end)).append(")'[")
                    .append(next).append(']');
            video = next;
        }
        if (!p.picture.isEmpty()) {
            cmd.addAll(List.of("-i", p.picture));
            String next = "video" + ++layer;
            graph.append(";[").append(input++).append(":v]scale=").append(width / 6).append(":-2[pic];[")
                    .append(video).append("][pic]overlay=W-w-W/40:H/40[").append(next).append(']');
            video = next;
        }
        graph.append(";[").append(video).append("]format=yuv420p[vout]");

        boolean audio = ownSound || !p.music.isEmpty() || !p.sounds.isEmpty();
        if (audio) mix(p, cmd, graph, input, ownSound);

        Path temp = work.resolve("export.part.mp4");
        cmd.addAll(List.of("-filter_complex", graph.toString(), "-map", "[vout]"));
        if (audio) cmd.addAll(List.of("-map", "[aout]", "-c:a", "aac", "-b:a", "192k"));
        cmd.addAll(List.of("-t", Filters.number(total), "-c:v", "libx264", "-preset", "veryfast",
                "-crf", p.quality == 0 ? "27" : p.quality == 1 ? "21" : "17",
                "-movflags", "+faststart", temp.toString()));
        Files.createDirectories(output.toAbsolutePath().getParent());
        Ffmpeg.run(cmd, work.resolve("export.log"));
        Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void clipSound(StringBuilder graph, Project.Segment s, int input, boolean has) {
        if (has) {
            graph.append('[').append(input).append(":a]asetpts=PTS-STARTPTS").append(tempo(s.speed))
                    .append(",volume=").append(Filters.number(s.volume / 100.0))
                    .append(",aresample=48000,aformat=channel_layouts=stereo,apad");
        } else {
            graph.append("anullsrc=r=48000:cl=stereo");
        }
        graph.append(",atrim=duration=").append(Filters.number(s.length())).append(",asetpts=PTS-STARTPTS[a")
                .append(input).append("];");
    }

    /** Adds music and sound effects and leaves the result in [aout]. */
    private static void mix(Project p, List<String> cmd, StringBuilder graph, int input, boolean ownSound) {
        double total = p.duration();
        StringBuilder mix = new StringBuilder("[quiet]");
        int count = 1;
        if (ownSound) {
            mix.append("[own]");
            count++;
        }
        graph.append(";anullsrc=r=48000:cl=stereo,atrim=0:").append(Filters.number(total)).append("[quiet]");
        if (!p.music.isEmpty()) {
            cmd.addAll(List.of("-stream_loop", "-1", "-i", p.music));
            graph.append(";[").append(input++).append(":a]atrim=0:").append(Filters.number(total))
                    .append(",volume=").append(Filters.number(p.musicVolume / 100.0)).append("[music]");
            mix.append("[music]");
            count++;
        }
        for (int i = 0; i < p.sounds.size(); i++) {
            Project.Sound s = p.sounds.get(i);
            cmd.addAll(List.of("-i", s.file));
            graph.append(";[").append(input++).append(":a]volume=").append(Filters.number(s.volume / 100.0))
                    .append(",adelay=").append((long) (s.at * 1000)).append(":all=1[s").append(i).append(']');
            mix.append("[s").append(i).append(']');
            count++;
        }
        graph.append(';').append(mix).append("amix=inputs=").append(count).append(":duration=first:normalize=0[aout]");
    }

    /** Only the sound of an edit, for the editor preview. False when the edit is silent. */
    public static boolean audio(String ffmpeg, Project p, Path work, Path wav) throws IOException, InterruptedException {
        Files.createDirectories(work);
        Map<String, Boolean> hasSound = new HashMap<>();
        for (Project.Segment s : p.segments) {
            if (!hasSound.containsKey(s.file)) hasSound.put(s.file, Ffmpeg.probe(ffmpeg, Path.of(s.file)).audio);
        }
        boolean ownSound = hasSound.containsValue(true);
        if (!ownSound && p.music.isEmpty() && p.sounds.isEmpty()) return false;
        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-nostdin"));
        StringBuilder graph = new StringBuilder();
        StringBuilder joined = new StringBuilder();
        int input = 0;
        if (ownSound) {
            for (Project.Segment s : p.segments) {
                cmd.addAll(List.of("-ss", Filters.number(s.in), "-t", Filters.number(s.out - s.in), "-i", s.file));
                clipSound(graph, s, input, hasSound.get(s.file));
                joined.append("[a").append(input++).append(']');
            }
            graph.append(joined).append("concat=n=").append(input).append(":v=0:a=1[own]");
        }
        mix(p, cmd, graph, input, ownSound);
        String filter = graph.charAt(0) == ';' ? graph.substring(1) : graph.toString();
        cmd.addAll(List.of("-filter_complex", filter, "-map", "[aout]",
                "-t", Filters.number(p.duration()), wav.toString()));
        Ffmpeg.run(cmd, work.resolve("preview.log"));
        return true;
    }

    /** atempo only accepts 0.5 to 2 per step. */
    private static String tempo(double speed) {
        StringBuilder out = new StringBuilder();
        while (speed > 2) {
            out.append(",atempo=2");
            speed /= 2;
        }
        while (speed < 0.5) {
            out.append(",atempo=0.5");
            speed /= 0.5;
        }
        return speed == 1 ? out.toString() : out.append(",atempo=").append(Filters.number(speed)).toString();
    }
}
