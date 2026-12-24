package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/**
 * Indexed raster state record (q-1182): glViewportIndexedf / glScissorIndexed /
 * glDepthRangeIndexed / glSampleMaski / glMinSampleShading had no seat at all, so
 * the calls vanished as no-ops or unknown symbols (census
 * Q1179-INDEXED-VIEWPORT-CENSUS-E83-2026-12-11.md). Index 0 is the single target
 * this renderer draws and also takes the scalar seats at the capture/hint routes;
 * this record keeps every index so queries answer per index and a higher index
 * never moves the scalar seat. Defaults follow GL: sample mask all ones,
 * min sample shading 0, depth range [0,1].
 */
public final class GlsmIndexedRasterState {
    private static final GlsmIndexedRasterState CURRENT = new GlsmIndexedRasterState();

    public static GlsmIndexedRasterState current() { return CURRENT; }

    private final Int2ObjectOpenHashMap<float[]> viewports = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<int[]> scissors = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<double[]> depthRanges = new Int2ObjectOpenHashMap<>();
    private final Int2IntOpenHashMap sampleMasks = new Int2IntOpenHashMap();
    private float minSampleShading;
    private long version;

    private GlsmIndexedRasterState() {
        // An index with no recorded mask answers the GL default, all ones.
        this.sampleMasks.defaultReturnValue(~0);
    }

    public void viewportIndexed(int index, float x, float y, float width, float height) {
        if (index < 0) return;
        this.viewports.put(index, new float[]{x, y, width, height});
        this.version++;
    }

    /** Recorded viewport for {@code index}, or null if never set. */
    public float[] viewport(int index) {
        float[] v = this.viewports.get(index);
        return v == null ? null : v.clone();
    }

    public void scissorIndexed(int index, int x, int y, int width, int height) {
        if (index < 0) return;
        this.scissors.put(index, new int[]{x, y, width, height});
        this.version++;
    }

    /** Recorded scissor box for {@code index}, or null if never set. */
    public int[] scissor(int index) {
        int[] s = this.scissors.get(index);
        return s == null ? null : s.clone();
    }

    public void depthRangeIndexed(int index, double near, double far) {
        if (index < 0) return;
        this.depthRanges.put(index, new double[]{
                Math.max(0.0D, Math.min(1.0D, near)), Math.max(0.0D, Math.min(1.0D, far))});
        this.version++;
    }

    /** Recorded depth range for {@code index}; GL default [0,1] if never set. */
    public double[] depthRange(int index) {
        double[] d = this.depthRanges.get(index);
        return d == null ? new double[]{0.0D, 1.0D} : d.clone();
    }

    public void sampleMaski(int index, int mask) {
        if (index < 0) return;
        this.sampleMasks.put(index, mask);
        this.version++;
    }

    /** Sample mask word for {@code index}; GL default is all ones. */
    public int sampleMask(int index) {
        return this.sampleMasks.get(index);
    }

    public void minSampleShading(float value) {
        this.minSampleShading = Math.max(0.0F, Math.min(1.0F, value));
        this.version++;
    }

    public float minSampleShading() { return this.minSampleShading; }

    /** Bumped on every recorded write; the replay key folds this in. */
    public long version() { return this.version; }
}
