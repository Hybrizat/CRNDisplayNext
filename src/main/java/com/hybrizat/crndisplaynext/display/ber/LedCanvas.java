package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.client.FontLoader;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;

/** One image pixel per LED, expanded into individual emitters for the world texture. */
final class LedCanvas {
    private static final FontRenderContext FRC = new FontRenderContext(null, false, true);
    static final int MAX_SCROLL_DOTS = 1024;

    enum Align { LEFT, CENTER, RIGHT }

    record Scroll(BufferedImage dots, int x, int y, int width) {}

    final BufferedImage dots;
    final List<Scroll> scrolls = new ArrayList<>();
    private final int background;

    LedCanvas(int width, int height, int background) {
        dots = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        this.background = background;
        fill(0, 0, width, height, background);
    }

    void fill(int x, int y, int w, int h, int color) {
        Graphics2D g = dots.createGraphics();
        g.setColor(new Color(color));
        g.fillRect(x, y, w, h);
        g.dispose();
    }

    static int textWidth(String text, int size) {
        return text.isBlank() ? 0 : (int) Math.ceil(layout(text, size).getBounds().getWidth());
    }

    void text(String text, int color, int size, int x, int y, int w, int h, Align align, boolean scroll) {
        text(text, color, size, x, y, w, h, align, scroll, background);
    }

    void boardText(LedBitmapFont font, String text, int color, int size,
                   int x, int y, int w, int h, Align align, boolean scroll, int scrollBackground) {
        if (text.isBlank() || w <= 0 || h <= 0) return;
        if (font == null || !font.paint(this, text, color, size, x, y, w, h, align, scroll, scrollBackground)) {
            text(text, color, size, x, y, w, h, align, scroll, scrollBackground);
        }
    }

    void boardText(LedBitmapFont font, String text, int color, int size,
                   int x, int y, int w, int h, Align align, boolean scroll) {
        boardText(font, text, color, size, x, y, w, h, align, scroll, background);
    }

    void text(String text, int color, int size, int x, int y, int w, int h, Align align, boolean scroll, int scrollBackground) {
        if (text.isBlank() || w <= 0 || h <= 0) return;
        TextLayout label = layout(text, size);
        Rectangle2D bounds = label.getBounds();
        if (bounds.isEmpty()) return;

        int naturalWidth = (int) Math.ceil(bounds.getWidth());
        if (scroll && naturalWidth > w) {
            if (naturalWidth + size <= MAX_SCROLL_DOTS) {
                BufferedImage strip = new BufferedImage(Math.max(w, naturalWidth + size), h, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = strip.createGraphics();
                g.setColor(new Color(scrollBackground));
                g.fillRect(0, 0, strip.getWidth(), h);
                draw(g, label, bounds, color, 0, 0, naturalWidth, h, Align.LEFT);
                scrolls.add(new Scroll(strip, x, y, w));
                return;
            }
            // Keep scrolling even when the text exceeds the maximum texture width.
            int count = text.codePointCount(0, text.length());
            int keep = Math.clamp((int) ((long) count * (MAX_SCROLL_DOTS - 2 * size) / naturalWidth), 0, count - 1);
            text(text.substring(0, text.offsetByCodePoints(0, keep)) + "…",
                color, size, x, y, w, h, align, true, scrollBackground);
            return;
        }
        Graphics2D g = dots.createGraphics();
        g.clipRect(x, y, w, h);
        draw(g, label, bounds, color, x, y, w, h, align);
    }

    private static void draw(Graphics2D g, TextLayout label, Rectangle2D bounds, int color,
                             int x, int y, int w, int h, Align align) {
        double scale = Math.min(1, h / bounds.getHeight());
        // Condense to the cell after fitting the cap height; preserve the row's baseline area.
        double scaleX = Math.min(scale, w / bounds.getWidth());
        double free = w - bounds.getWidth() * scaleX;
        double margin = switch (align) {
            case LEFT -> 0;
            case CENTER -> free / 2;
            case RIGHT -> free;
        };
        g.setColor(new Color(color));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.translate(Math.round(x + margin), Math.round(y + (h - bounds.getHeight() * scale) / 2));
        g.scale(scaleX, scale);
        label.draw(g, (float) -bounds.getX(), (float) -bounds.getY());
        g.dispose();
    }

    private static TextLayout layout(String text, int size) {
        Font primary = FontLoader.bold(size);
        AttributedString styled = new AttributedString(text);
        for (int i = 0; i < text.length();) {
            int codePoint = text.codePointAt(i);
            int end = i + Character.charCount(codePoint);
            Font font = primary.canDisplay(codePoint) ? primary : Character.isBmpCodePoint(codePoint)
                ? FontLoader.resolveFor(primary, (char) codePoint) : new Font(Font.SANS_SERIF, Font.BOLD, size);
            styled.addAttribute(TextAttribute.FONT, font, i, end);
            i = end;
        }
        return new TextLayout(styled.getIterator(), FRC);
    }

    static BufferedImage emitterTexture(BufferedImage dots) {
        // Keep the largest multi-block boards within a practical texture budget.
        int pitch = (long) dots.getWidth() * dots.getHeight() > 64_000 ? 2 : 3;
        int w = dots.getWidth();
        int h = dots.getHeight();
        BufferedImage texture = new BufferedImage(w * pitch, h * pitch, BufferedImage.TYPE_INT_RGB);
        int[] source = ((DataBufferInt) dots.getRaster().getDataBuffer()).getData();
        int[] pixels = ((DataBufferInt) texture.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int color = source[y * w + x] & 0xFFFFFF;
                int face = color == 0 ? 0x151515 : color;
                int grid = (face & 0xFEFEFE) >>> 1;
                for (int py = 0; py < pitch; py++) {
                    int i = (y * pitch + py) * w * pitch + x * pitch;
                    for (int px = 0; px < pitch; px++) {
                        pixels[i + px] = px == pitch - 1 || py == pitch - 1 ? grid : face;
                    }
                }
            }
        }
        return texture;
    }
}
