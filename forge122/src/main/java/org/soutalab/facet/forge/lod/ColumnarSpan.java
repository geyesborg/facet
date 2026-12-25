package org.soutalab.facet.forge.lod;

import java.util.Arrays;

/**
 * Columnar Voxel Span (DESIGN-LANE4 §2.1, D-L4-2): 8 bytes packed into a single primitive
 * {@code long} (zero per-span object allocation) representing a vertical run {@code [yMin..yMax]}
 * inclusive of uniform LOD material in a column.
 * <p>
 * Bit layout (64 bits):
 * <ul>
 *   <li>bits 0..7:   {@code yMin} (0..255)</li>
 *   <li>bits 8..15:  {@code yMax} (0..255, inclusive)</li>
 *   <li>bits 16..31: {@code materialId} (1..65535; 0 = air is never stored)</li>
 *   <li>bits 32..46: {@code tintRgb15} (RGB555 quantized biome tint)</li>
 *   <li>bits 47..50: {@code skyLight} (0..15)</li>
 *   <li>bits 51..54: {@code blockLight} (0..15)</li>
 *   <li>bits 55..63: {@code flags} (9 bits: water, translucent, emissive, leaf, reserved)</li>
 * </ul>
 */
public final class ColumnarSpan {

    public static final int FLAG_WATER = 1 << 0;
    public static final int FLAG_TRANSLUCENT = 1 << 1;
    public static final int FLAG_EMISSIVE = 1 << 2;
    public static final int FLAG_LEAF = 1 << 3;

    public static final int TINT_WHITE_RGB15 = packRgb15(255, 255, 255);

    private static final int SHIFT_YMAX = 8;
    private static final int SHIFT_MATERIAL = 16;
    private static final int SHIFT_TINT = 32;
    private static final int SHIFT_SKY = 47;
    private static final int SHIFT_BLOCK = 51;
    private static final int SHIFT_FLAGS = 55;

    private ColumnarSpan() {
    }

    public static long pack(int yMin, int yMax, int materialId, int tintRgb15,
                            int skyLight, int blockLight, int flags) {
        requireYRange(yMin, yMax);
        // 0 stays packable: the disk reader tolerates stored air spans and
        // downsample2x2 re-packs materials read back from existing spans.
        // Anything wider would wrap onto a different material (65536 onto air).
        requireRange("materialId", materialId, 0, 0xFFFF);
        requireRange("tintRgb15", tintRgb15, 0, 0x7FFF);
        requireRange("skyLight", skyLight, 0, 0xF);
        requireRange("blockLight", blockLight, 0, 0xF);
        requireRange("flags", flags, 0, 0x1FF);
        return (yMin & 0xFFL)
                | ((yMax & 0xFFL) << SHIFT_YMAX)
                | ((materialId & 0xFFFFL) << SHIFT_MATERIAL)
                | ((tintRgb15 & 0x7FFFL) << SHIFT_TINT)
                | ((skyLight & 0xFL) << SHIFT_SKY)
                | ((blockLight & 0xFL) << SHIFT_BLOCK)
                | ((flags & 0x1FFL) << SHIFT_FLAGS);
    }

    public static int yMin(long span) {
        return (int) (span & 0xFFL);
    }

    public static int yMax(long span) {
        return (int) ((span >>> SHIFT_YMAX) & 0xFFL);
    }

    public static int materialId(long span) {
        return (int) ((span >>> SHIFT_MATERIAL) & 0xFFFFL);
    }

    public static int tintRgb15(long span) {
        return (int) ((span >>> SHIFT_TINT) & 0x7FFFL);
    }

    public static int skyLight(long span) {
        return (int) ((span >>> SHIFT_SKY) & 0xFL);
    }

    public static int blockLight(long span) {
        return (int) ((span >>> SHIFT_BLOCK) & 0xFL);
    }

    public static int flags(long span) {
        return (int) ((span >>> SHIFT_FLAGS) & 0x1FFL);
    }

    public static boolean isWater(long span) {
        return (flags(span) & FLAG_WATER) != 0;
    }

    public static boolean isTranslucent(long span) {
        return (flags(span) & FLAG_TRANSLUCENT) != 0;
    }

    public static boolean isEmissive(long span) {
        return (flags(span) & FLAG_EMISSIVE) != 0;
    }

    public static boolean isLeaf(long span) {
        return (flags(span) & FLAG_LEAF) != 0;
    }

    public static long withYRange(long span, int yMin, int yMax) {
        requireYRange(yMin, yMax);
        return (span & ~0xFFFFL) | (yMin & 0xFFL) | ((yMax & 0xFFL) << SHIFT_YMAX);
    }

    private static void requireYRange(int yMin, int yMax) {
        requireRange("yMin", yMin, 0, 0xFF);
        requireRange("yMax", yMax, 0, 0xFF);
        if (yMin > yMax) {
            throw new IllegalArgumentException(
                    "yMin must not exceed yMax: " + yMin + " > " + yMax);
        }
    }

    private static void requireRange(String field, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    field + " must be in " + min + ".." + max + ": " + value);
        }
    }

    /** Packs 8-bit RGB into RGB555 (15 bits). */
    public static int packRgb15(int r8, int g8, int b8) {
        requireRange("r8", r8, 0, 0xFF);
        requireRange("g8", g8, 0, 0xFF);
        requireRange("b8", b8, 0, 0xFF);
        int r5 = (r8 >>> 3) & 0x1F;
        int g5 = (g8 >>> 3) & 0x1F;
        int b5 = (b8 >>> 3) & 0x1F;
        return r5 | (g5 << 5) | (b5 << 10);
    }

    public static int unpackR8(int rgb15) {
        requireRange("rgb15", rgb15, 0, 0x7FFF);
        int r5 = rgb15 & 0x1F;
        return (r5 << 3) | (r5 >>> 2);
    }

    public static int unpackG8(int rgb15) {
        requireRange("rgb15", rgb15, 0, 0x7FFF);
        int g5 = (rgb15 >>> 5) & 0x1F;
        return (g5 << 3) | (g5 >>> 2);
    }

    public static int unpackB8(int rgb15) {
        requireRange("rgb15", rgb15, 0, 0x7FFF);
        int b5 = (rgb15 >>> 10) & 0x1F;
        return (b5 << 3) | (b5 >>> 2);
    }

    /**
     * Thread-local scratch workspace for zero-allocation 2×2 column downsampling.
     */
    public static final class DownsampleScratch {
        final long[] merged = new long[256];
        final long[] filtered = new long[256];
        final int[] cursors = new int[4];
        final int[] mats = new int[4];
        final int[] counts = new int[4];
    }

    /**
     * Merges four ascending-Y span columns (2×2 horizontal children) into one downsampled column
     * following DESIGN-LANE4 §2.1 rules 1–5:
     * <ol>
     *   <li>Linear Y-ascending sweep using scratch arrays (zero per-call allocation).</li>
     *   <li>Opaque spans present in &ge; 2 children win by mode material (ties break to topmost/first).</li>
     *   <li>Water spans ({@code isWater}) are preserved as independent spans whenever water is
     *       present and not covered by &ge; 2 opaque children in the same Y interval (lakes/rivers
     *       remain visible instead of being crushed by land).</li>
     *   <li>{@code skyLight} and {@code blockLight} take the maximum across contributing children;
     *       {@code tintRgb15} takes the channel average.</li>
     *   <li>Spans thinner than {@code minThickness} (1 for L1, 2 for L2, 4 for L3+) are absorbed
     *       into an adjacent compatible span when touching.</li>
     * </ol>
     *
     * @return the number of spans written into {@code outSpans[outOffset ..]}
     */
    public static int downsample2x2(
            long[] c0, int off0, int len0,
            long[] c1, int off1, int len1,
            long[] c2, int off2, int len2,
            long[] c3, int off3, int len3,
            int minThickness,
            DownsampleScratch scratch,
            long[] outSpans, int outOffset) {

        // Each child is a slice of a span table. A negative length would
        // silently drop that whole child column from the merge, and a
        // slice past its array would throw inside the sweep instead of
        // naming the bad table. Refuse both here, before any merging.
        // An empty slice at the array end stays legal.
        requireSlice("c0", c0, off0, len0);
        requireSlice("c1", c1, off1, len1);
        requireSlice("c2", c2, off2, len2);
        requireSlice("c3", c3, off3, len3);
        if (scratch == null) {
            throw new IllegalArgumentException("scratch must not be null");
        }
        if (outSpans == null) {
            throw new IllegalArgumentException("outSpans must not be null");
        }
        if (outOffset < 0 || outOffset > outSpans.length) {
            throw new IllegalArgumentException(
                    "outOffset must be in 0.." + outSpans.length + ": " + outOffset);
        }
        // Documented thicknesses are 1/2/4; a value below 1 used to fall
        // into the minThickness <= 1 branch and silently mean 1, so a
        // caller that computed a bad thickness got L1 absorption with no
        // signal. Production passes 2 (L2) or 4 (L3+).
        if (minThickness < 1) {
            throw new IllegalArgumentException(
                    "minThickness must be at least 1: " + minThickness);
        }

        long[][] cols = {c0, c1, c2, c3};
        int[] offs = {off0, off1, off2, off3};
        int[] lens = {len0, len1, len2, len3};
        int[] idx = scratch.cursors;
        idx[0] = 0;
        idx[1] = 0;
        idx[2] = 0;
        idx[3] = 0;

        int mergedCount = 0;
        int y = 0;

        while (y < 256) {
            int nextEvent = 256;
            boolean anyActive = false;

            for (int i = 0; i < 4; i++) {
                while (idx[i] < lens[i] && yMax(cols[i][offs[i] + idx[i]]) < y) {
                    idx[i]++;
                }
                if (idx[i] < lens[i]) {
                    long s = cols[i][offs[i] + idx[i]];
                    int sMin = yMin(s);
                    int sMax = yMax(s);
                    if (sMin > y) {
                        if (sMin < nextEvent) {
                            nextEvent = sMin;
                        }
                    } else {
                        anyActive = true;
                        int endExcl = sMax + 1;
                        if (endExcl < nextEvent) {
                            nextEvent = endExcl;
                        }
                    }
                }
            }

            if (!anyActive) {
                y = nextEvent;
                continue;
            }

            int segEnd = nextEvent - 1;

            // Gather active spans in [y..segEnd]
            int opaqueCount = 0;
            int waterCount = 0;
            int transCount = 0;
            int maxSkyOpaque = 0, maxBlockOpaque = 0;
            int sumROpaque = 0, sumGOpaque = 0, sumBOpaque = 0;
            int opaqueFlags = 0;

            int maxSkyWater = 0, maxBlockWater = 0;
            int sumRWater = 0, sumGWater = 0, sumBWater = 0;
            int waterMat = 0;
            int waterFlags = 0;

            int maxSkyTrans = 0, maxBlockTrans = 0;
            int sumRTrans = 0, sumGTrans = 0, sumBTrans = 0;
            int transMat = 0;
            int transFlags = 0;

            int uniqueOpaque = 0;
            int[] mats = scratch.mats;
            int[] counts = scratch.counts;

            for (int i = 0; i < 4; i++) {
                if (idx[i] >= lens[i]) {
                    continue;
                }
                long s = cols[i][offs[i] + idx[i]];
                if (yMin(s) > y) {
                    continue;
                }
                int fl = flags(s);
                int mat = materialId(s);
                int tint = tintRgb15(s);
                int sk = skyLight(s);
                int bl = blockLight(s);

                if ((fl & FLAG_WATER) != 0) {
                    waterCount++;
                    waterMat = mat;
                    waterFlags |= fl;
                    if (sk > maxSkyWater) maxSkyWater = sk;
                    if (bl > maxBlockWater) maxBlockWater = bl;
                    sumRWater += unpackR8(tint);
                    sumGWater += unpackG8(tint);
                    sumBWater += unpackB8(tint);
                } else if ((fl & FLAG_TRANSLUCENT) != 0) {
                    transCount++;
                    transMat = mat;
                    transFlags |= fl;
                    if (sk > maxSkyTrans) maxSkyTrans = sk;
                    if (bl > maxBlockTrans) maxBlockTrans = bl;
                    sumRTrans += unpackR8(tint);
                    sumGTrans += unpackG8(tint);
                    sumBTrans += unpackB8(tint);
                } else {
                    opaqueCount++;
                    opaqueFlags |= fl;
                    if (sk > maxSkyOpaque) maxSkyOpaque = sk;
                    if (bl > maxBlockOpaque) maxBlockOpaque = bl;
                    sumROpaque += unpackR8(tint);
                    sumGOpaque += unpackG8(tint);
                    sumBOpaque += unpackB8(tint);

                    boolean found = false;
                    for (int u = 0; u < uniqueOpaque; u++) {
                        if (mats[u] == mat) {
                            counts[u]++;
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        mats[uniqueOpaque] = mat;
                        counts[uniqueOpaque] = 1;
                        uniqueOpaque++;
                    }
                }
            }

            long chosen = 0L;
            if (opaqueCount >= 2) {
                int bestMat = mats[0];
                int bestCnt = counts[0];
                for (int u = 1; u < uniqueOpaque; u++) {
                    if (counts[u] > bestCnt) {
                        bestCnt = counts[u];
                        bestMat = mats[u];
                    }
                }
                int avgTint = packRgb15(sumROpaque / opaqueCount,
                        sumGOpaque / opaqueCount, sumBOpaque / opaqueCount);
                // Keep max light across all active children (including adjacent glowing/sky-lit)
                int sk = Math.max(maxSkyOpaque, Math.max(maxSkyWater, maxSkyTrans));
                int bl = Math.max(maxBlockOpaque, Math.max(maxBlockWater, maxBlockTrans));
                chosen = pack(y, segEnd, bestMat, avgTint, sk, bl, opaqueFlags & ~(FLAG_WATER | FLAG_TRANSLUCENT));
            } else if (waterCount >= 1) {
                int avgTint = packRgb15(sumRWater / waterCount,
                        sumGWater / waterCount, sumBWater / waterCount);
                int sk = Math.max(maxSkyWater, maxSkyOpaque);
                int bl = Math.max(maxBlockWater, maxBlockOpaque);
                chosen = pack(y, segEnd, waterMat, avgTint, sk, bl, waterFlags | FLAG_WATER | FLAG_TRANSLUCENT);
            } else if (transCount >= 2) {
                int avgTint = packRgb15(sumRTrans / transCount,
                        sumGTrans / transCount, sumBTrans / transCount);
                chosen = pack(y, segEnd, transMat, avgTint, maxSkyTrans, maxBlockTrans, transFlags);
            }

            if (chosen != 0L) {
                // Coalesce with previous span if contiguous and identical attributes
                if (mergedCount > 0) {
                    long prev = scratch.merged[mergedCount - 1];
                    if (yMax(prev) + 1 == y && sameAttributes(prev, chosen)) {
                        scratch.merged[mergedCount - 1] = withYRange(prev, yMin(prev), segEnd);
                    } else {
                        scratch.merged[mergedCount++] = chosen;
                    }
                } else {
                    scratch.merged[mergedCount++] = chosen;
                }
            }

            y = nextEvent;
        }

        // Rule 5: absorb thin non-water spans when minThickness > 1
        int outCount = 0;
        if (minThickness <= 1 || mergedCount <= 1) {
            requireOutCapacity(outSpans, outOffset, mergedCount);
            System.arraycopy(scratch.merged, 0, outSpans, outOffset, mergedCount);
            return mergedCount;
        }

        for (int i = 0; i < mergedCount; i++) {
            long s = scratch.merged[i];
            int thickness = yMax(s) - yMin(s) + 1;
            if (thickness < minThickness && !isWater(s) && !isEmissive(s) && outCount > 0) {
                long prev = scratch.filtered[outCount - 1];
                if (!isWater(prev) && yMax(prev) + 1 == yMin(s)) {
                    scratch.filtered[outCount - 1] = withYRange(prev, yMin(prev), yMax(s));
                    continue;
                }
            }
            if (outCount > 0) {
                long prev = scratch.filtered[outCount - 1];
                if (yMax(prev) + 1 == yMin(s) && sameAttributes(prev, s)) {
                    scratch.filtered[outCount - 1] = withYRange(prev, yMin(prev), yMax(s));
                    continue;
                }
            }
            scratch.filtered[outCount++] = s;
        }

        requireOutCapacity(outSpans, outOffset, outCount);
        System.arraycopy(scratch.filtered, 0, outSpans, outOffset, outCount);
        return outCount;
    }

    // A short output table used to surface only as arraycopy's unnamed
    // IndexOutOfBoundsException, after the whole merge ran. Name the
    // shortfall instead; a buffer that fits is copied exactly as before.
    // (ColumnGrid.downsample always reserves 256 slots, the most a
    // 0..255 column can produce, so production never trips this.)
    private static void requireOutCapacity(long[] outSpans, int outOffset, int count) {
        int capacity = outSpans.length - outOffset;
        if (count > capacity) {
            throw new IllegalArgumentException(
                    "outSpans holds " + capacity + " spans at outOffset " + outOffset
                            + " but downsample produced " + count);
        }
    }

    private static void requireSlice(String name, long[] col, int offset, int length) {
        if (col == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        if (offset < 0 || length < 0 || offset > col.length - length) {
            throw new IllegalArgumentException(
                    name + " slice offset=" + offset + " length=" + length
                            + " does not fit array length " + col.length);
        }
    }

    private static boolean sameAttributes(long a, long b) {
        return (a & ~0xFFFFL) == (b & ~0xFFFFL);
    }

    /**
     * Compact immutable block of columns for a chunk (8×8 at L1) or tile (32×32 at any LOD).
     * Stores all spans contiguously in a single {@code long[]} with per-column offsets to minimize
     * object headers and GC pressure.
     */
    public static final class ColumnGrid {
        public final int width;
        public final long[] spans;
        public final int[] offsets;
        public final int[] lengths;

        public ColumnGrid(int width, long[] spans, int[] offsets, int[] lengths) {
            // The table shape is the contract every consumer indexes by:
            // mesher, stitchers and the disk encoder all read
            // offsets/lengths[z * width + x] and spans[offset .. offset+length)
            // without re-checking. A grid that does not fit that shape must
            // be refused here, where the producer is, instead of aliasing
            // another column's spans or throwing inside a later consumer.
            // Slack spans past the last column and columns sharing a span
            // range stay legal: the disk reader and stitchers produce both.
            if (width <= 0) {
                throw new IllegalArgumentException("width must be positive: " + width);
            }
            if (spans == null) {
                throw new IllegalArgumentException("spans must not be null");
            }
            if (offsets == null) {
                throw new IllegalArgumentException("offsets must not be null");
            }
            if (lengths == null) {
                throw new IllegalArgumentException("lengths must not be null");
            }
            long cols = (long) width * width;
            if (offsets.length != cols) {
                throw new IllegalArgumentException(
                        "offsets length must be width*width (" + cols + "): " + offsets.length);
            }
            if (lengths.length != cols) {
                throw new IllegalArgumentException(
                        "lengths length must be width*width (" + cols + "): " + lengths.length);
            }
            for (int i = 0; i < offsets.length; i++) {
                int offset = offsets[i];
                int length = lengths[i];
                if (offset < 0 || length < 0 || offset > spans.length - length) {
                    throw new IllegalArgumentException(
                            "column " + i + " span range offset=" + offset + " length=" + length
                                    + " does not fit spans length " + spans.length);
                }
            }
            this.width = width;
            this.spans = spans;
            this.offsets = offsets;
            this.lengths = lengths;
        }

        public int columnIndex(int x, int z) {
            // Naming a column outside the grid must not alias one inside
            // it: x == width is the first column of the next row and
            // x == -1 (z > 0) the last column of the previous row, so an
            // unchecked index silently hands the caller another column's
            // spans. The one production caller loops 0..width-1.
            if (x < 0 || x >= width || z < 0 || z >= width) {
                throw new IllegalArgumentException(
                        "column x=" + x + " z=" + z + " is outside a width " + width + " grid");
            }
            return z * width + x;
        }

        public int spanCount() {
            return spans.length;
        }

        public long estimatedBytes() {
            return 48L + (long) spans.length * 8L + (long) offsets.length * 4L + (long) lengths.length * 4L;
        }

        public static ColumnGrid empty(int width) {
            // Validate before allocating: width*width overflows int
            // negative for width in 46341..65535, which used to throw an
            // unnamed NegativeArraySizeException here instead of the
            // constructor's named width/shape refusal.
            long cols = (long) width * width;
            if (width <= 0 || cols > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(
                        "width must be positive with a width*width table that fits: " + width);
            }
            int n = (int) cols;
            return new ColumnGrid(width, new long[0], new int[n], new int[n]);
        }

        /**
         * Downsamples a {@code 2W × 2W} child grid into a {@code W × W} parent grid.
         */
        public ColumnGrid downsample(int minThickness, DownsampleScratch scratch) {
            // 2x2 children only tile an even width; an odd width would
            // silently drop its last row/column, and width 1 has no child
            // grid at all. Refuse instead of returning a smaller world.
            if ((width & 1) != 0 || width < 2) {
                throw new IllegalArgumentException(
                        "downsample needs an even width >= 2: " + width);
            }
            int half = width >>> 1;
            int outCols = half * half;
            int[] outOff = new int[outCols];
            int[] outLen = new int[outCols];
            long[] buf = new long[Math.max(64, spans.length / 2)];
            int cursor = 0;

            for (int z = 0; z < half; z++) {
                int cz = z << 1;
                for (int x = 0; x < half; x++) {
                    int cx = x << 1;
                    int i0 = cz * width + cx;
                    int i1 = cz * width + (cx + 1);
                    int i2 = (cz + 1) * width + cx;
                    int i3 = (cz + 1) * width + (cx + 1);

                    if (cursor + 256 > buf.length) {
                        buf = Arrays.copyOf(buf, Math.max(buf.length * 2, cursor + 256));
                    }
                    int written = downsample2x2(
                            spans, offsets[i0], lengths[i0],
                            spans, offsets[i1], lengths[i1],
                            spans, offsets[i2], lengths[i2],
                            spans, offsets[i3], lengths[i3],
                            minThickness, scratch, buf, cursor);
                    int outIdx = z * half + x;
                    outOff[outIdx] = cursor;
                    outLen[outIdx] = written;
                    cursor += written;
                }
            }
            return new ColumnGrid(half, Arrays.copyOf(buf, cursor), outOff, outLen);
        }
    }
}
