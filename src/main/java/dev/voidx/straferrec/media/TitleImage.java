package dev.voidx.straferrec.media;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

/** Draws a text title as a transparent PNG the size of the video. */
final class TitleImage {
    private TitleImage() {}

    static void write(Project.Title title, int width, int height, Path out) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int size = height * (title.size + 1) / 30;
        String family = title.font == 1 ? Font.SERIF : title.font == 2 ? Font.MONOSPACED : Font.SANS_SERIF;
        g.setFont(new Font(family, Font.BOLD, size));
        FontMetrics m = g.getFontMetrics();
        while (m.stringWidth(title.text) > width * 9 / 10 && size > 10) {
            g.setFont(new Font(family, Font.BOLD, --size));
            m = g.getFontMetrics();
        }
        int x = (width - m.stringWidth(title.text)) / 2;
        int y = title.position == 0 ? height / 12 + m.getAscent()
                : title.position == 1 ? height / 2 + m.getAscent() / 2 : height - height / 12;
        g.setColor(new Color(0, 0, 0, 170));
        int shadow = Math.max(2, size / 14);
        g.drawString(title.text, x + shadow, y + shadow);
        g.setColor(new Color(Project.COLORS[Math.floorMod(title.color, Project.COLORS.length)]));
        g.drawString(title.text, x, y);
        g.dispose();
        ImageIO.write(image, "png", out.toFile());
    }
}
