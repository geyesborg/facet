package org.soutalab.facet.core.shader;

/**
 * What a pack's terrain programs read from each vertex, beyond the packed quad itself (design
 * section 2.3, gap G-5). When a program set's requirements change, the section store regenerates
 * only the auxiliary columns the new requirements ask for - the 16-byte main slab never changes
 * shape - and a section whose auxiliary column is missing yet is drawn under the store's
 * fully-armed rule, never with garbage. The {@link #midTexCoord()} requirement drives a second,
 * independent column (one {@code vec2} per logical quad over both quad kinds, based by
 * {@code SectionDesc.midTexCoordBase}) under the same materialize/release discipline; the two
 * columns never share a base or a lifetime. The {@link #midBlock()} requirement drives a third
 * column of the same discipline (four packed {@code int}s per logical quad over both quad
 * kinds, based by {@code SectionDesc.midBlockBase}): the Iris {@code at_midBlock} value -
 * per-corner block-centre offsets in 1/64-block units plus the block's light emission - which
 * the mesher bakes from each corner's own block.
 */
public record TerrainVertexRequirements(
        boolean mcEntity,
        boolean normal,
        boolean tangent,
        boolean midTexCoord,
        boolean midBlock) {

    /** No auxiliary data at all: the pack-OFF terrain shape. */
    public static final TerrainVertexRequirements NONE =
            new TerrainVertexRequirements(false, false, false, false, false);

    /** Requirements without a mid-block column (the pre-supply shape). */
    public TerrainVertexRequirements(
            boolean mcEntity,
            boolean normal,
            boolean tangent,
            boolean midTexCoord) {
        this(mcEntity, normal, tangent, midTexCoord, false);
    }

    /** Bytes of auxiliary column each axis quad needs under these requirements (the mc_Entity short). */
    public int auxiliaryBytesPerQuad() {
        return mcEntity ? 2 : 0;
    }

    public boolean needsAuxiliaryColumn() {
        return mcEntity;
    }

    /**
     * Bytes of mid-texcoord column each logical quad (axis or general) needs under these
     * requirements: one {@code vec2} of the original quad's UV centre, computed by the mesher
     * (Q8 ruling, ledger D-137). The column is driven by this requirement alone - it is not
     * part of the mc_Entity auxiliary column and does not share its base.
     */
    public int midTexCoordBytesPerQuad() {
        return midTexCoord ? 8 : 0;
    }

    public boolean needsMidTexCoordColumn() {
        return midTexCoord;
    }

    /**
     * Bytes of mid-block column each logical quad (axis or general) needs under these
     * requirements: four packed {@code int}s, one per corner. The column is driven by this
     * requirement alone - it shares neither base nor lifetime with the mc_Entity or
     * mid-texcoord columns.
     */
    public int midBlockBytesPerQuad() {
        return midBlock ? 16 : 0;
    }

    public boolean needsMidBlockColumn() {
        return midBlock;
    }
}
