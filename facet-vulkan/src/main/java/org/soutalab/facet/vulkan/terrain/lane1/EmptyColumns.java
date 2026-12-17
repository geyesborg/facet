package org.soutalab.facet.vulkan.terrain.lane1;

/**
 * The shared zero-length forms of a section's optional columns (auxiliary ids, mid-texcoord,
 * mid-block). A column the mesh ran without is empty on every upload, and an empty array has
 * no state to own, copy or permute in place, so the producers and the store hand out these
 * instances instead of a new array per upload and per retained section.
 */
public final class EmptyColumns {

    public static final short[] SHORTS = new short[0];
    public static final float[] FLOATS = new float[0];
    public static final int[] INTS = new int[0];

    private EmptyColumns() {
    }
}
