package org.soutalab.facet.forge.util;

/**
 * Wrapped texel indices for one cloud-cell build (item 672).
 * <p>
 * The cloud-cell build samples the cloud mask once per grid cell and, in fancy
 * mode, four more times per occupied cell for the neighbour checks. Every sample used to run two
 * {@link Math#floorMod(int, int)} divisions, so a single rebuild paid on the order of ten thousand
 * integer divisions for indices that only ever move one step at a time along each axis. The wrapped
 * index of every grid position on one axis is computed once here ({@code 2 * extent + 2} divisions
 * per axis, covering the one-step neighbour overhang on both sides), and the build then reads the
 * samples out of the two arrays.
 * <p>
 * This class is pure arithmetic with no Minecraft dependency so the equivalence with the
 * per-sample {@code floorMod} form is pinned by unit tests.
 */
public final class CloudCellIndex {
    /**
     * CloudRenderer wraps the render offset by the uploaded dimension, then translates
     * its texture matrix in units of 1/256. Supply the difference to the mask's offset
     * in its own texel units. Both offsets use signed remainders and repeat on sampling.
     */
    public static float textureOffsetCorrection(int offset, int maskSize, int forgeSize) {
        // Both sizes are texture dimensions, so a non-positive one is a caller
        // bug: zero divides by zero here, and a negative size would hand back
        // a correction for a texture that cannot exist instead of failing at
        // the call that supplied it.
        if (maskSize <= 0 || forgeSize <= 0) {
            throw new IllegalArgumentException(
                    "texture sizes must be positive: maskSize=" + maskSize + " forgeSize=" + forgeSize);
        }
        return (offset % maskSize) / (float) maskSize - (offset % forgeSize) / 256.0F;
    }

    private CloudCellIndex() {
    }

    /**
     * {@return} an array of {@code count} wrapped indices where element {@code k} is
     * {@code Math.floorMod(offset + from + k, period)}.
     */
    public static int[] axisIndices(int offset, int from, int count, int period) {
        // The period is a mask dimension and the count an array length, so
        // both are refused when impossible instead of failing later and
        // elsewhere: a negative period makes floorMod answer negative
        // "wrapped" indices that then index the mask, and a negative count
        // is a NegativeArraySizeException with no parameter named. The sum
        // is widened before wrapping so an offset near the int ends wraps
        // as the formula above states instead of overflowing first.
        if (period <= 0) {
            throw new IllegalArgumentException("period must be positive: " + period);
        }
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative: " + count);
        }
        int[] indices = new int[count];
        for (int k = 0; k < count; k++) {
            indices[k] = (int) Math.floorMod((long) offset + from + k, (long) period);
        }
        return indices;
    }

    /**
     * {@return} the mask sample at grid position {@code (i, j)} of a build whose grid starts at
     * index {@code -extent} on both axes, using the precomputed axis arrays. {@code columns} must
     * hold {@code axisIndices(offU, -extent - 1, 2 * extent + 2, maskW)} and {@code rowBases} the
     * same for the V axis multiplied by {@code maskW}, so element {@code i + extent + 1} /
     * {@code j + extent + 1} is the wrapped index of grid position {@code i} / {@code j} and the
     * arrays also cover the {@code i - 1} / {@code i + 1} neighbour positions the build reads.
     */
    public static boolean occupied(boolean[] mask, int[] columns, int[] rowBases, int extent, int i, int j) {
        return mask[rowBases[j + extent + 1] + columns[i + extent + 1]];
    }
}
