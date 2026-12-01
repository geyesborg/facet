package org.soutalab.facet.vulkan.terrain.lane1;

import java.util.Objects;

/**
 * One built section's geometry in the mesher's own storage shape (S2-b-perf CPU-4): the
 * per-layer backing arrays of the forge driver's {@code MeshBuffers}, carried by reference
 * so the store can bulk-copy them into the slab without materialising a
 * {@code PackedAxisQuad} / {@code GeneralQuad} object - and two list copies - per quad on
 * the render thread.
 * <p>
 * Layout per layer (SOLID, CUTOUT, TRANSLUCENT): axis quads are {@code axisCounts[layer] * 4}
 * packed words in {@code axisWords[layer]} (the {@code PackedAxisQuad} word order); general
 * quads are {@code generalCounts[layer] * 12} position floats in
 * {@code generalPositions[layer]} plus {@code generalCounts[layer] * 9} meta words in
 * {@code generalMeta[layer]} ([textureIndex, lightWord, normalPacked, flags, uvPacked x4,
 * shade] - exactly the 36 meta bytes of the 84 B slab layout, after the 48 position bytes). When
 * {@code auxEnabled} is set, {@code axisAux[layer]} and {@code generalAux[layer]} hold one
 * {@code mc_Entity} id per quad of that layer and kind. {@code cornerLight} is the per-corner
 * light column in the store's layout (every axis quad's two words in layer order, then every
 * general quad's - the shape {@code SectionGeometry.cornerLight()} carries on the object
 * path), or an empty array when the mesh produced none. When {@code midEnabled} is set,
 * {@code axisMid[layer]} and {@code generalMid[layer]} hold the {@code mc_midTexCoord}
 * column's two floats per quad of that layer (the centre of the original quad's UVs, Q8 /
 * ledger D-137). When {@code midBlockEnabled} is set, {@code axisMidBlock[layer]} and
 * {@code generalMidBlock[layer]} hold the {@code at_midBlock} column's four packed ints per
 * quad of that layer (one per corner).
 * <p>
 * <b>Borrowed arrays:</b> the components are the producer's live buffers. They are valid
 * only for the duration of the {@code uploadRaw} call and must not be retained; the store
 * copies what it needs (the slab bytes, and the retained auxiliary column) synchronously.
 */
public record SectionGeometryRaw(
        int[][] axisWords,
        int[] axisCounts,
        short[][] axisAux,
        boolean auxEnabled,
        float[][] generalPositions,
        int[][] generalMeta,
        int[] generalCounts,
        int[] cornerLight,
        float[][] axisMid,
        float[][] generalMid,
        boolean midEnabled,
        short[][] generalAux,
        int[][] axisMidBlock,
        int[][] generalMidBlock,
        boolean midBlockEnabled) {

    /** Raw geometry without a mid-texcoord column. */
    public SectionGeometryRaw(
            int[][] axisWords,
            int[] axisCounts,
            short[][] axisAux,
            boolean auxEnabled,
            float[][] generalPositions,
            int[][] generalMeta,
            int[] generalCounts,
            int[] cornerLight) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta,
                generalCounts, cornerLight,
                new float[TerrainSectionStore.LAYER_COUNT][],
                new float[TerrainSectionStore.LAYER_COUNT][], false,
                new short[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][], false);
    }

    /** Raw geometry with a mid-texcoord column but no general aux or mid-block column. */
    public SectionGeometryRaw(
            int[][] axisWords,
            int[] axisCounts,
            short[][] axisAux,
            boolean auxEnabled,
            float[][] generalPositions,
            int[][] generalMeta,
            int[] generalCounts,
            int[] cornerLight,
            float[][] axisMid,
            float[][] generalMid,
            boolean midEnabled) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta,
                generalCounts, cornerLight, axisMid, generalMid, midEnabled,
                new short[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][], false);
    }

    public SectionGeometryRaw {
        Objects.requireNonNull(axisWords, "axisWords");
        Objects.requireNonNull(axisCounts, "axisCounts");
        Objects.requireNonNull(axisAux, "axisAux");
        Objects.requireNonNull(generalPositions, "generalPositions");
        Objects.requireNonNull(generalMeta, "generalMeta");
        Objects.requireNonNull(generalCounts, "generalCounts");
        Objects.requireNonNull(axisMid, "axisMid");
        Objects.requireNonNull(generalMid, "generalMid");
        Objects.requireNonNull(generalAux, "generalAux");
        Objects.requireNonNull(axisMidBlock, "axisMidBlock");
        Objects.requireNonNull(generalMidBlock, "generalMidBlock");
        for (int layer = 0; layer < generalAux.length && layer < TerrainSectionStore.LAYER_COUNT;
                layer++) {
            if (generalAux[layer] == null) {
                generalAux[layer] = new short[0];
            }
            if (axisMidBlock[layer] == null) {
                axisMidBlock[layer] = new int[0];
            }
            if (generalMidBlock[layer] == null) {
                generalMidBlock[layer] = new int[0];
            }
        }
        cornerLight = cornerLight == null ? new int[0] : cornerLight;
        int quadTotal = axisCounts[0] + axisCounts[1] + axisCounts[2]
                + generalCounts[0] + generalCounts[1] + generalCounts[2];
        if (cornerLight.length != 0 && cornerLight.length != quadTotal * 2) {
            throw new IllegalArgumentException("raw cornerLight must hold two words per quad: "
                    + cornerLight.length + " words for " + quadTotal + " quads");
        }
        if (axisWords.length != TerrainSectionStore.LAYER_COUNT
                || axisCounts.length != TerrainSectionStore.LAYER_COUNT
                || axisAux.length != TerrainSectionStore.LAYER_COUNT
                || generalPositions.length != TerrainSectionStore.LAYER_COUNT
                || generalMeta.length != TerrainSectionStore.LAYER_COUNT
                || generalCounts.length != TerrainSectionStore.LAYER_COUNT
                || axisMid.length != TerrainSectionStore.LAYER_COUNT
                || generalMid.length != TerrainSectionStore.LAYER_COUNT
                || generalAux.length != TerrainSectionStore.LAYER_COUNT
                || axisMidBlock.length != TerrainSectionStore.LAYER_COUNT
                || generalMidBlock.length != TerrainSectionStore.LAYER_COUNT) {
            throw new IllegalArgumentException("raw geometry is per-layer ("
                    + TerrainSectionStore.LAYER_COUNT + " layers)");
        }
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            if (axisCounts[layer] < 0 || generalCounts[layer] < 0
                    || axisWords[layer].length < axisCounts[layer] * 4
                    || generalPositions[layer].length < generalCounts[layer] * 12
                    || generalMeta[layer].length < generalCounts[layer] * 9
                    || (auxEnabled && (axisAux[layer].length < axisCounts[layer]
                            || generalAux[layer] == null
                            || generalAux[layer].length < generalCounts[layer]))
                    || (midEnabled && (axisMid[layer] == null
                            || axisMid[layer].length < axisCounts[layer] * 2
                            || generalMid[layer] == null
                            || generalMid[layer].length < generalCounts[layer] * 2))
                    || (midBlockEnabled && (axisMidBlock[layer] == null
                            || axisMidBlock[layer].length < axisCounts[layer] * 4
                            || generalMidBlock[layer] == null
                            || generalMidBlock[layer].length < generalCounts[layer] * 4))) {
                throw new IllegalArgumentException("raw geometry layer " + layer
                        + " arrays are shorter than their counts");
            }
        }
    }

    public int axisQuadCount() {
        return axisCounts[0] + axisCounts[1] + axisCounts[2];
    }

    public int generalQuadCount() {
        return generalCounts[0] + generalCounts[1] + generalCounts[2];
    }

    /**
     * The auxiliary column in the store's shape: every axis quad's id in layer order, then
     * every general quad's - the corner-light column's numbering - or an empty array when
     * the mesh ran without one. The one allocation the raw path still makes per upload,
     * matching what the list path's {@code auxColumn()} did.
     */
    public short[] concatenatedAux() {
        if (!auxEnabled) {
            return new short[0];
        }
        short[] out = new short[axisQuadCount() + generalQuadCount()];
        int cursor = 0;
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(axisAux[layer], 0, out, cursor, axisCounts[layer]);
            cursor += axisCounts[layer];
        }
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(generalAux[layer], 0, out, cursor, generalCounts[layer]);
            cursor += generalCounts[layer];
        }
        return out;
    }

    /**
     * The mid-block column in the store's shape: every axis quad's four packed ints in
     * layer order, then every general quad's - the corner-light column's numbering - or an
     * empty array when the mesh ran without one.
     */
    public int[] midBlockColumn() {
        if (!midBlockEnabled) {
            return new int[0];
        }
        int[] out = new int[(axisQuadCount() + generalQuadCount()) * 4];
        int cursor = 0;
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(axisMidBlock[layer], 0, out, cursor, axisCounts[layer] * 4);
            cursor += axisCounts[layer] * 4;
        }
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(generalMidBlock[layer], 0, out, cursor, generalCounts[layer] * 4);
            cursor += generalCounts[layer] * 4;
        }
        return out;
    }

    /**
     * The mid-texcoord column in the store's shape: every axis quad's two floats in layer
     * order, then every general quad's - the corner-light column's numbering - or an empty
     * array when the mesh ran without one.
     */
    public float[] midTexCoords() {
        if (!midEnabled) {
            return new float[0];
        }
        float[] out = new float[(axisQuadCount() + generalQuadCount()) * 2];
        int cursor = 0;
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(axisMid[layer], 0, out, cursor, axisCounts[layer] * 2);
            cursor += axisCounts[layer] * 2;
        }
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            System.arraycopy(generalMid[layer], 0, out, cursor, generalCounts[layer] * 2);
            cursor += generalCounts[layer] * 2;
        }
        return out;
    }

    @Override
    public String toString() {
        return "SectionGeometryRaw[axis=" + axisQuadCount() + ", general=" + generalQuadCount()
                + ", aux=" + (auxEnabled ? axisQuadCount() + generalQuadCount() : 0)
                + ", mid=" + (midEnabled ? axisQuadCount() + generalQuadCount() : 0)
                + ", midBlock=" + (midBlockEnabled ? axisQuadCount() + generalQuadCount() : 0) + "]";
    }

    // Records would compare the array components by reference; equality is not part of this
    // carrier's contract (it is consumed once, synchronously), so keep identity semantics
    // explicit instead of pretending a deep comparison exists.
    @Override
    public boolean equals(Object other) {
        return this == other;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }
}
