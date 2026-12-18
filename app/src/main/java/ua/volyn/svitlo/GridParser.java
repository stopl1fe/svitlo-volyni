package ua.volyn.svitlo;

import java.io.IOException;

final class GridParser {
    static final int WIDTH = 1750;
    static final int HEIGHT = 2250;
    private static final int POWER = 0xb9c8d7;
    private static final int OUTAGE = 0x446e9b;
    private static final int WHITE = 0xffffff;
    private static final int FIRST_SLOT_X = 206;
    private static final int SLOT_WIDTH = 65;
    private static final int ROW_HEIGHT = 60;
    private static final int[] FIRST_ROW_Y = {448, 1339};

    interface Pixels {
        int at(int x, int y);
    }

    static long[] parse(int width, int height, Pixels pixels) throws IOException {
        if (width != WIDTH || height != HEIGHT) {
            throw new IOException("Unexpected schedule dimensions");
        }
        long[] result = new long[Schedule.GROUP_COUNT];
        for (int half = 0; half < FIRST_ROW_Y.length; half++) {
            for (int group = 0; group < result.length; group++) {
                int y = FIRST_ROW_Y[half] + ROW_HEIGHT * group;
                for (int slot = 0; slot < 24; slot++) {
                    int x = FIRST_SLOT_X + SLOT_WIDTH * slot;
                    if (rgb(pixels, x - 32, y) != WHITE
                            || rgb(pixels, x, y - 29) != WHITE
                            || rgb(pixels, x, y + 29) != WHITE) {
                        throw new IOException("Unexpected schedule grid");
                    }
                    int color = rgb(pixels, x, y);
                    if ((color != POWER && color != OUTAGE)
                            || rgb(pixels, x - 12, y - 8) != color
                            || rgb(pixels, x + 12, y + 8) != color) {
                        result[group] = -1;
                    } else if (color == OUTAGE && result[group] >= 0) {
                        result[group] |= 1L << (half * 24 + slot);
                    }
                }
            }
        }
        return result;
    }

    private static int rgb(Pixels pixels, int x, int y) {
        return pixels.at(x, y) & 0xffffff;
    }
}
