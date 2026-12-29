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

    static String number(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
