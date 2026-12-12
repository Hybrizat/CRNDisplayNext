package com.hybrizat.crndisplaynext.display.ber;

import com.hybrizat.crndisplaynext.CRNDisplayNextMod;
import com.hybrizat.crndisplaynext.client.FontLoader;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Native BDF glyphs, drawn one source pixel per LED. */
final class LedBitmapFont {
    private static final String ROOT = "/assets/crndisplaynext/fonts/fusion-pixel/";
    private static final int SCROLL_GAP = 12;

    private record Glyph(int advance, int x, int y, int width, int[] rows) {}

    private static final class Japanese {
        private static final LedBitmapFont FONT = load("ja");
    }

    private static final class SimplifiedChinese {
        private static final LedBitmapFont FONT = load("zh_hans");
    }

    private final Map<Integer, Glyph> glyphs;

    private LedBitmapFont(Map<Integer, Glyph> glyphs) {
        this.glyphs = glyphs;
    }

    static LedBitmapFont forLanguage(String code) {
        if (FontLoader.hasCustomBold()) return null;
        if (code.equals("zh_cn")) return SimplifiedChinese.FONT;
        return code.startsWith("zh_") ? null : Japanese.FONT;
    }

    boolean paint(LedCanvas canvas, String text, int color, int size, int x, int y, int w, int h,
                  LedCanvas.Align align, boolean scroll, int background) {
        if (text.codePoints().noneMatch(LedBitmapFont::isCjk)) return false;
        List<Glyph> line = new ArrayList<>();
        int offset = 0;
        int left = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            Glyph glyph = glyphs.get(cp);
            // Let TextLayout handle combining marks, bidirectional text and missing glyphs.
            byte direction = Character.getDirectionality(cp);
            if (glyph == null || glyph.advance <= 0 || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                || direction == Character.DIRECTIONALITY_NONSPACING_MARK) return false;
            line.add(glyph);
            if (glyph.width > 0) {
                left = Math.min(left, offset + glyph.x);
                right = Math.max(right, offset + glyph.x + glyph.width);
                top = Math.min(top, glyph.y);
                bottom = Math.max(bottom, glyph.y + glyph.rows.length);
            }
            offset += glyph.advance;
        }
        if (left == Integer.MAX_VALUE) return false;
        int inkWidth = right - left;
        int inkHeight = bottom - top;
        if (inkHeight > h) return false;
        int originY = (h - inkHeight) / 2 - top;
        if (inkWidth > w) {
            // Keep normal short destinations stationary if they fit with the fallback face.
            if (!scroll || inkWidth + SCROLL_GAP > LedCanvas.MAX_SCROLL_DOTS || LedCanvas.textWidth(text, size) <= w) {
                return false;
            }
            var strip = new BufferedImage(inkWidth + SCROLL_GAP, h, BufferedImage.TYPE_INT_RGB);
            var g = strip.createGraphics();
            g.setColor(new Color(background));
            g.fillRect(0, 0, strip.getWidth(), h);
            g.dispose();
            draw(strip, line, color, -left, originY);
            canvas.scrolls.add(new LedCanvas.Scroll(strip, x, y, w));
        } else {
            int margin = switch (align) {
                case LEFT -> 0;
                case CENTER -> (w - inkWidth) / 2;
                case RIGHT -> w - inkWidth;
            };
            draw(canvas.dots, line, color, x + margin - left, y + originY);
        }
        return true;
    }

    private static boolean isCjk(int cp) {
        var script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
            || script == Character.UnicodeScript.KATAKANA;
    }

    private static void draw(BufferedImage image, List<Glyph> line, int color, int x, int y) {
        for (Glyph glyph : line) {
            for (int row = 0; row < glyph.rows.length; row++) {
                int bits = glyph.rows[row];
                while (bits != 0) {
                    int bit = Integer.numberOfTrailingZeros(bits);
                    image.setRGB(x + glyph.x + glyph.width - 1 - bit, y + glyph.y + row, color);
                    bits &= bits - 1;
                }
            }
            x += glyph.advance;
        }
    }

    private static LedBitmapFont load(String variant) {
        String resource = ROOT + "fusion-pixel-12px-monospaced-" + variant + ".bdf.gz";
        try (var input = LedBitmapFont.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("Missing resource " + resource);
            try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(input), StandardCharsets.UTF_8))) {
                return new LedBitmapFont(loadGlyphs(reader));
            }
        } catch (IOException | IllegalArgumentException e) {
            CRNDisplayNextMod.LOGGER.warn("Could not load JRE LED bitmap font {}", variant, e);
            return null;
        }
    }

    private static Map<Integer, Glyph> loadGlyphs(BufferedReader reader) throws IOException {
        Map<Integer, Glyph> glyphs = new HashMap<>();
        int cp = -1;
        int advance = 0;
        int x = 0;
        int y = 0;
        int width = 0;
        int height = 0;
        for (String line; (line = reader.readLine()) != null;) {
            if (line.startsWith("ENCODING ")) {
                cp = Integer.parseInt(line.substring(9));
            } else if (line.startsWith("DWIDTH ")) {
                advance = Integer.parseInt(line.substring(7, line.indexOf(' ', 7)));
            } else if (line.startsWith("BBX ")) {
                String[] box = line.split(" ");
                width = Integer.parseInt(box[1]);
                height = Integer.parseInt(box[2]);
                x = Integer.parseInt(box[3]);
                y = -height - Integer.parseInt(box[4]);
            } else if (line.equals("BITMAP") && width >= 0 && width <= 16 && height >= 0 && height <= 16
                && Character.isValidCodePoint(cp) && cp != 0xFFFE) {
                int[] rows = new int[height];
                for (int i = 0; i < height; i++) {
                    String row = reader.readLine();
                    if (row == null) throw new IOException("Truncated BDF glyph");
                    rows[i] = Integer.parseInt(row, 16) >>> ((8 - width % 8) % 8);
                }
                glyphs.put(cp, trim(advance, x, y, width, rows));
            }
        }
        if (glyphs.isEmpty()) throw new IOException("No BDF glyphs parsed");
        return glyphs;
    }

    private static Glyph trim(int advance, int x, int y, int width, int[] rows) {
        int first = 0;
        int last = rows.length;
        int union = 0;
        while (first < last && rows[first] == 0) first++;
        while (last > first && rows[last - 1] == 0) last--;
        if (first == last) return new Glyph(advance, 0, 0, 0, new int[0]);
        for (int i = first; i < last; i++) union |= rows[i];
        int inkWidth = Integer.SIZE - Integer.numberOfLeadingZeros(union);
        int trailing = Integer.numberOfTrailingZeros(union);
        int[] cropped = new int[last - first];
        for (int i = first; i < last; i++) cropped[i - first] = rows[i] >>> trailing;
        return new Glyph(advance, x + width - inkWidth, y + first, inkWidth - trailing, cropped);
    }
}
