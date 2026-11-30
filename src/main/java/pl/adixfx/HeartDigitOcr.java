package pl.adixfx;

import net.minecraft.client.texture.NativeImage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Small numeric OCR for the selected screen area. It is intentionally limited
 * to digits and an optional decimal separator because the scanned overlay is
 * expected to contain a health number, not arbitrary text.
 */
final class HeartDigitOcr {
    private static final String[][] DIGITS = {
            {"01110", "10001", "10011", "10101", "11001", "10001", "01110"}, // 0
            {"00100", "01100", "00100", "00100", "00100", "00100", "01110"}, // 1
            {"01110", "10001", "00001", "00010", "00100", "01000", "11111"}, // 2
            {"11110", "00001", "00001", "01110", "00001", "00001", "11110"}, // 3
            {"00010", "00110", "01010", "10010", "11111", "00010", "00010"}, // 4
            {"11111", "10000", "10000", "11110", "00001", "00001", "11110"}, // 5
            {"01110", "10000", "10000", "11110", "10001", "10001", "01110"}, // 6
            {"11111", "00001", "00010", "00100", "01000", "01000", "01000"}, // 7
            {"01110", "10001", "10001", "01110", "10001", "10001", "01110"}, // 8
            {"01110", "10001", "10001", "01111", "00001", "00001", "01110"}  // 9
    };

    private HeartDigitOcr() {
    }

    static Float read(NativeImage image, int x, int y, int width, int height) {
        if (image == null || width < 4 || height < 5
                || x < 0 || y < 0 || x + width > image.getWidth()
                || y + height > image.getHeight()) {
            return null;
        }

        int[] background = estimateBackground(image, x, y, width, height);
        boolean[][] mask = new boolean[height][width];
        int minY = height;
        int maxY = -1;

        for (int py = 0; py < height; py++) {
            for (int px = 0; px < width; px++) {
                int color = image.getColorArgb(x + px, y + py);
                int alpha = (color >>> 24) & 255;
                int red = (color >>> 16) & 255;
                int green = (color >>> 8) & 255;
                int blue = color & 255;

                if (alpha < 100) {
                    continue;
                }

                int max = Math.max(red, Math.max(green, blue));
                int min = Math.min(red, Math.min(green, blue));
                int brightness = (red + green + blue) / 3;
                int distance = Math.abs(red - background[0])
                        + Math.abs(green - background[1])
                        + Math.abs(blue - background[2]);

                boolean whiteOrGrayText = min >= 135 && max >= 165;
                boolean goldText = red >= 175 && green >= 95 && blue <= 145;
                boolean vividText = max >= 205 && max - min >= 75;
                boolean darkTextOnLightBackground =
                        brightness <= 105 && background[3] >= 175 && distance >= 130;

                boolean likelyText = whiteOrGrayText || goldText
                        || vividText || darkTextOnLightBackground;
                if (likelyText && (distance >= 75 || background[3] <= 65
                        || darkTextOnLightBackground)) {
                    mask[py][px] = true;
                    minY = Math.min(minY, py);
                    maxY = Math.max(maxY, py);
                }
            }
        }

        if (maxY < minY) {
            return null;
        }

        List<Glyph> glyphs = splitGlyphs(mask, width, height, minY, maxY);
        if (glyphs.isEmpty()) {
            return null;
        }

        StringBuilder text = new StringBuilder();
        for (Glyph glyph : glyphs) {
            if (glyph.isDecimalPoint(maxY - minY + 1)) {
                if (text.length() > 0 && text.indexOf(".") < 0) {
                    text.append('.');
                }
                continue;
            }

            int digit = classify(mask, glyph);
            if (digit >= 0) {
                text.append((char) ('0' + digit));
            }
        }

        if (text.length() == 0 || text.toString().equals(".")) {
            return null;
        }

        try {
            float value = Float.parseFloat(text.toString());
            return Float.isFinite(value) && value >= 0.0f && value <= 500.0f
                    ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int[] estimateBackground(NativeImage image, int x, int y, int width, int height) {
        int count = Math.max(1, width * 2 + height * 2 - 4);
        int[] reds = new int[count];
        int[] greens = new int[count];
        int[] blues = new int[count];
        int index = 0;

        for (int px = 0; px < width; px += Math.max(1, width / 160)) {
            index = addColor(image.getColorArgb(x + px, y), reds, greens, blues, index);
            index = addColor(image.getColorArgb(x + px, y + height - 1), reds, greens, blues, index);
        }
        for (int py = 1; py < height - 1; py += Math.max(1, height / 100)) {
            index = addColor(image.getColorArgb(x, y + py), reds, greens, blues, index);
            index = addColor(image.getColorArgb(x + width - 1, y + py), reds, greens, blues, index);
        }

        if (index == 0) {
            return new int[]{0, 0, 0, 0};
        }
        Arrays.sort(reds, 0, index);
        Arrays.sort(greens, 0, index);
        Arrays.sort(blues, 0, index);
        int middle = index / 2;
        int red = reds[middle];
        int green = greens[middle];
        int blue = blues[middle];
        return new int[]{red, green, blue, (red + green + blue) / 3};
    }

    private static int addColor(int color, int[] reds, int[] greens, int[] blues, int index) {
        if (index >= reds.length) {
            return index;
        }
        reds[index] = (color >>> 16) & 255;
        greens[index] = (color >>> 8) & 255;
        blues[index] = color & 255;
        return index + 1;
    }

    private static List<Glyph> splitGlyphs(
            boolean[][] mask, int width, int height, int globalMinY, int globalMaxY
    ) {
        boolean[] activeColumns = new boolean[width];
        for (int px = 0; px < width; px++) {
            for (int py = globalMinY; py <= globalMaxY; py++) {
                if (mask[py][px]) {
                    activeColumns[px] = true;
                    break;
                }
            }
        }

        List<Glyph> result = new ArrayList<>();
        int start = -1;
        for (int px = 0; px <= width; px++) {
            boolean active = px < width && activeColumns[px];
            if (active && start < 0) {
                start = px;
            } else if (!active && start >= 0) {
                int minGlyphY = height;
                int maxGlyphY = -1;
                int pixels = 0;
                for (int gx = start; gx < px; gx++) {
                    for (int gy = globalMinY; gy <= globalMaxY; gy++) {
                        if (mask[gy][gx]) {
                            minGlyphY = Math.min(minGlyphY, gy);
                            maxGlyphY = Math.max(maxGlyphY, gy);
                            pixels++;
                        }
                    }
                }
                if (pixels >= 2 && maxGlyphY >= minGlyphY) {
                    result.add(new Glyph(start, px - 1, minGlyphY, maxGlyphY, pixels));
                }
                start = -1;
            }
        }

        return result;
    }

    private static int classify(boolean[][] mask, Glyph glyph) {
        int sourceWidth = glyph.maxX - glyph.minX + 1;
        int sourceHeight = glyph.maxY - glyph.minY + 1;
        if (sourceWidth <= 0 || sourceHeight < 4) {
            return -1;
        }

        double scale = Math.min(5.0 / sourceWidth, 7.0 / sourceHeight);
        int targetWidth = Math.max(1, Math.min(5, (int) Math.round(sourceWidth * scale)));
        int targetHeight = Math.max(1, Math.min(7, (int) Math.round(sourceHeight * scale)));
        int offsetX = (5 - targetWidth) / 2;
        int offsetY = (7 - targetHeight) / 2;

        boolean[][] normalized = new boolean[7][5];
        for (int sy = glyph.minY; sy <= glyph.maxY; sy++) {
            for (int sx = glyph.minX; sx <= glyph.maxX; sx++) {
                if (!mask[sy][sx]) {
                    continue;
                }
                int tx = offsetX + Math.min(targetWidth - 1,
                        (int) ((sx - glyph.minX + 0.5) * targetWidth / sourceWidth));
                int ty = offsetY + Math.min(targetHeight - 1,
                        (int) ((sy - glyph.minY + 0.5) * targetHeight / sourceHeight));
                normalized[ty][tx] = true;
            }
        }

        int bestDigit = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int digit = 0; digit < DIGITS.length; digit++) {
            int distance = 0;
            for (int row = 0; row < 7; row++) {
                for (int column = 0; column < 5; column++) {
                    boolean expected = DIGITS[digit][row].charAt(column) == '1';
                    if (normalized[row][column] != expected) {
                        distance++;
                    }
                }
            }
            if (distance < bestDistance) {
                bestDistance = distance;
                bestDigit = digit;
            }
        }

        return bestDistance <= 13 ? bestDigit : -1;
    }

    private record Glyph(int minX, int maxX, int minY, int maxY, int pixels) {
        boolean isDecimalPoint(int fullHeight) {
            int width = maxX - minX + 1;
            int height = maxY - minY + 1;
            return width <= 3 && height <= Math.max(2, fullHeight / 3)
                    && minY + height / 2 >= fullHeight * 0.55;
        }
    }
}
