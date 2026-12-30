package dev.voidx.straferrec.media;

import java.util.Locale;

final class Filters {
    private Filters() {}

    static String look(int look) {
        return switch (look) {
            case 1 -> ",eq=contrast=1.1:saturation=0.9,colorbalance=rs=-0.05:bs=0.08:rh=0.08:bh=-0.05";
            case 2 -> ",eq=contrast=1.08:saturation=1.4";
            case 3 -> ",colorbalance=rm=0.1:bm=-0.1";
            case 4 -> ",colorbalance=rm=-0.1:bm=0.1";
            case 5 -> ",hue=s=0,eq=contrast=1.1";
            case 6 -> ",colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131";
            default -> "";
        };
    }

    /** Picture effects in the style of shader packs. The tag keeps labels unique. */
    static String shader(int shader, int tag) {
        return switch (shader) {
            case 1 -> glow(tag, 12, 0.6);
            case 2 -> glow(tag, 24, 0.45) + ",eq=saturation=1.2:gamma=1.08";
            case 3 -> ",vignette=PI/4";
            case 4 -> ",unsharp=5:5:1.0,eq=contrast=1.08:saturation=1.15";
            case 5 -> ",eq=brightness=-0.08:saturation=0.7,colorbalance=rs=-0.15:bs=0.2:rm=-0.1:bm=0.15,vignette=PI/4";
            case 6 -> ",colorbalance=rs=0.12:rm=0.1:bm=-0.12:rh=0.05,eq=saturation=1.2:gamma=1.05";
            default -> "";
        };
    }

    private static String glow(int tag, int blur, double strength) {
        String a = "[ga" + tag + "]";
        String b = "[gb" + tag + "]";
        String c = "[gc" + tag + "]";
        return ",format=gbrp,split" + a + b + ";" + b + "gblur=sigma=" + blur + c + ";" + a + c
                + "blend=all_mode=screen:all_opacity=" + number(strength) + ",format=yuv420p";
    }

    static String number(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
