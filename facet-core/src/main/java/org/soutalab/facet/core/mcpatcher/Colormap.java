package org.soutalab.facet.core.mcpatcher;

import java.util.Arrays;

/**
 * A Custom Colors colormap image (q-facet-v041-0044): the pack PNG
 * (conventionally 256x256) sampled by biome temperature and rainfall
 * exactly the way vanilla samples its built-in grass/foliage tables —
 * rainfall is first scaled by temperature, then both axes are
 * inverted into pixel coordinates. Pixels are ARGB ints, row-major;
 * the image decoding itself (PNG) is the loader's job, so this class
 * stays free of AWT.
 */
public final class Colormap {

    private final int[] argb;
    private final int width;
    private final int height;

    public Colormap(int[] argb, int width, int height) {
        if (argb == null || width <= 0 || height <= 0 || (long) width * (long) height > argb.length) {
            throw new IllegalArgumentException("colormap pixels do not cover " + width + "x" + height);
        }
        // Snapshot only the width*height prefix colorAt can sample:
        // retaining the caller's array would let a producer writing
        // into it after install move the palette, and would keep an
        // oversized backing array alive whole.
        this.argb = Arrays.copyOf(argb, (int) ((long) width * (long) height));
        this.width = width;
        this.height = height;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** The colour for a biome climate, as an RGB int (alpha dropped, vanilla form). */
    public int colorAt(double temperature, double rainfall) {
        double temp = clamp01(temperature);
        double rain = clamp01(rainfall) * temp;
        int x = (int) ((1.0 - temp) * (width - 1));
        int y = (int) ((1.0 - rain) * (height - 1));
        return argb[y * width + x] & 0xFFFFFF;
    }

    private static double clamp01(double v) {
        return !(v > 0.0) ? 0.0 : v > 1.0 ? 1.0 : v;
    }
}
