package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.geometry.GeneralQuad;

import java.util.Objects;

/**
 * One built section's geometry in the mesher's own storage shape (S2-b-perf CPU-4): the
 * per-layer backing arrays of the forge driver's {@code MeshBuffers}, carried by reference
 * so the store can bulk-copy them into the slab without materialising a
 * {@code PackedAxisQuad} / {@code GeneralQuad} object - and two list copies - per quad on
 * the render thread.
 * <p>
 * The meshing worker supplies {@code generalWords} in slab order and owns the
 * preparation of the translucent metadata. Its centroid array is independent of
 * the borrowed mesh arrays and can be retained by the store.
 * <p>
 * Layout per layer (SOLID, CUTOUT, TRANSLUCENT): axis quads are {@code axisCounts[layer] * 4}
 * packed words in {@code axisWords[layer]} (the {@code PackedAxisQuad} word order); general
 * quads are {@code generalCounts[layer] * 12} position floats in
 * {@code generalPositions[layer]} plus {@code generalCounts[layer] * 9} meta words in
 * {@code generalMeta[layer]} ([textureIndex, lightWord, normalPacked, flags, uvPacked x4,
 * shade] - exactly the 36 meta bytes of the 84 B slab layout, after the 48 position bytes). When
 * {@code auxEnabled} is set, {@code axisAux[layer]} and {@code generalAux[layer]} hold one
 * {@code mc_Entity} id per quad of that layer and kind. The per-corner light column rides
 * per layer as {@code axisLight[layer]} / {@code generalLight[layer]} (two words per quad of
 * that layer and kind): the store writes the six runs straight into the light segment in its
 * layout order (every axis quad in layer order, then every general quad's - the shape {@code
 * SectionGeometry.cornerLight()} carries on the object path), so no concatenated copy of the
 * column is ever materialised (earlyS7). A carrier whose light arrays are all empty holds no
 * column - the mesher-produced-none shape. When {@code midEnabled} is set,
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
        int[][] axisLight,
        int[][] generalLight,
        float[][] axisMid,
        float[][] generalMid,
        boolean midEnabled,
        short[][] generalAux,
        int[][] axisMidBlock,
        int[][] generalMidBlock,
        boolean midBlockEnabled,
        int[][] generalWords,
        TerrainSectionStore.TranslucentMeta preparedTranslucent,
        int[] preparedFaceCounts,
        int sectionFlags,
        int[] precomputedClusterBounds) {

    /** Raw geometry with prepared face counts and section flags, without precomputed cluster bounds. */
    public SectionGeometryRaw(int[][] axisWords, int[] axisCounts, short[][] axisAux,
            boolean auxEnabled, float[][] generalPositions, int[][] generalMeta, int[] generalCounts,
            int[][] axisLight, int[][] generalLight, float[][] axisMid, float[][] generalMid,
            boolean midEnabled, short[][] generalAux, int[][] axisMidBlock, int[][] generalMidBlock,
            boolean midBlockEnabled, int[][] generalWords,
            TerrainSectionStore.TranslucentMeta preparedTranslucent,
            int[] preparedFaceCounts, int sectionFlags) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta, generalCounts,
                axisLight, generalLight, axisMid, generalMid, midEnabled, generalAux, axisMidBlock,
                generalMidBlock, midBlockEnabled, generalWords, preparedTranslucent,
                preparedFaceCounts, sectionFlags, null);
    }

    /** Raw geometry with prepared translucent meta and section flags, without pre-bucketed face counts. */
    public SectionGeometryRaw(int[][] axisWords, int[] axisCounts, short[][] axisAux,
            boolean auxEnabled, float[][] generalPositions, int[][] generalMeta, int[] generalCounts,
            int[][] axisLight, int[][] generalLight, float[][] axisMid, float[][] generalMid,
            boolean midEnabled, short[][] generalAux, int[][] axisMidBlock, int[][] generalMidBlock,
            boolean midBlockEnabled, int[][] generalWords,
            TerrainSectionStore.TranslucentMeta preparedTranslucent,
            int sectionFlags) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta, generalCounts,
                axisLight, generalLight, axisMid, generalMid, midEnabled, generalAux, axisMidBlock,
                generalMidBlock, midBlockEnabled, generalWords, preparedTranslucent, null, sectionFlags);
    }

    /** Raw geometry with worker-prepared generalWords & translucentMeta, without pre-bucketed face counts or flags. */
    public SectionGeometryRaw(int[][] axisWords, int[] axisCounts, short[][] axisAux,
            boolean auxEnabled, float[][] generalPositions, int[][] generalMeta, int[] generalCounts,
            int[][] axisLight, int[][] generalLight, float[][] axisMid, float[][] generalMid,
            boolean midEnabled, short[][] generalAux, int[][] axisMidBlock, int[][] generalMidBlock,
            boolean midBlockEnabled, int[][] generalWords,
            TerrainSectionStore.TranslucentMeta preparedTranslucent) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta, generalCounts,
                axisLight, generalLight, axisMid, generalMid, midEnabled, generalAux, axisMidBlock,
                generalMidBlock, midBlockEnabled, generalWords, preparedTranslucent, null, 0);
    }

    /** Raw geometry in the split-column form. */
    public SectionGeometryRaw(int[][] axisWords, int[] axisCounts, short[][] axisAux,
            boolean auxEnabled, float[][] generalPositions, int[][] generalMeta, int[] generalCounts,
            int[][] axisLight, int[][] generalLight, float[][] axisMid, float[][] generalMid,
            boolean midEnabled, short[][] generalAux, int[][] axisMidBlock, int[][] generalMidBlock,
            boolean midBlockEnabled) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta, generalCounts,
                axisLight, generalLight, axisMid, generalMid, midEnabled, generalAux, axisMidBlock,
                generalMidBlock, midBlockEnabled, null, null, null, 0);
    }


    /** Raw geometry without a mid-texcoord column. */
    public SectionGeometryRaw(
            int[][] axisWords,
            int[] axisCounts,
            short[][] axisAux,
            boolean auxEnabled,
            float[][] generalPositions,
            int[][] generalMeta,
            int[] generalCounts,
            int[][] axisLight,
            int[][] generalLight) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta,
                generalCounts, axisLight, generalLight,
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
            int[][] axisLight,
            int[][] generalLight,
            float[][] axisMid,
            float[][] generalMid,
            boolean midEnabled) {
        this(axisWords, axisCounts, axisAux, auxEnabled, generalPositions, generalMeta,
                generalCounts, axisLight, generalLight, axisMid, generalMid, midEnabled,
                new short[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][],
                new int[TerrainSectionStore.LAYER_COUNT][], false);
    }

    public SectionGeometryRaw {
        Objects.requireNonNull(axisWords, "axisWords");
        Objects.requireNonNull(axisCounts, "axisCounts");
        Objects.requireNonNull(axisAux, "axisAux");
        if (generalWords == null) {
            Objects.requireNonNull(generalPositions, "generalPositions");
            Objects.requireNonNull(generalMeta, "generalMeta");
        } else {
            Objects.requireNonNull(preparedTranslucent, "preparedTranslucent");
        }
        Objects.requireNonNull(generalCounts, "generalCounts");
        Objects.requireNonNull(axisMid, "axisMid");
        Objects.requireNonNull(generalMid, "generalMid");
        Objects.requireNonNull(generalAux, "generalAux");
        Objects.requireNonNull(axisMidBlock, "axisMidBlock");
        Objects.requireNonNull(generalMidBlock, "generalMidBlock");
        Objects.requireNonNull(axisLight, "axisLight");
        Objects.requireNonNull(generalLight, "generalLight");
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
        // The corner-light column's length rule, in its per-layer shape: either every
        // layer holds at least its two words per quad (backing arrays may be longer -
        // they are the mesher's growable storage), or no layer holds anything (the
        // mesher-produced-none shape). A partial column is rejected, as the
        // concatenated column's exact-length rule rejected it.
        if (axisLight.length == TerrainSectionStore.LAYER_COUNT
                && generalLight.length == TerrainSectionStore.LAYER_COUNT
                && axisCounts.length == TerrainSectionStore.LAYER_COUNT
                && generalCounts.length == TerrainSectionStore.LAYER_COUNT) {
            boolean lightAbsent = true;
            boolean lightComplete = true;
            for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
                if (axisLight[layer] == null) {
                    axisLight[layer] = new int[0];
                }
                if (generalLight[layer] == null) {
                    generalLight[layer] = new int[0];
                }
                lightAbsent &= axisLight[layer].length == 0 && generalLight[layer].length == 0;
                lightComplete &= axisLight[layer].length >= axisCounts[layer] * 2
                        && generalLight[layer].length >= generalCounts[layer] * 2;
            }
            if (!lightAbsent && !lightComplete) {
                throw new IllegalArgumentException("raw corner light must hold two words"
                        + " per quad in every layer, or no column at all");
            }
        }
        if (axisWords.length != TerrainSectionStore.LAYER_COUNT
                || axisCounts.length != TerrainSectionStore.LAYER_COUNT
                || axisAux.length != TerrainSectionStore.LAYER_COUNT
                || (generalWords == null
                        ? generalPositions.length != TerrainSectionStore.LAYER_COUNT
                                || generalMeta.length != TerrainSectionStore.LAYER_COUNT
                        : generalWords.length != TerrainSectionStore.LAYER_COUNT)
                || generalCounts.length != TerrainSectionStore.LAYER_COUNT
                || axisLight.length != TerrainSectionStore.LAYER_COUNT
                || generalLight.length != TerrainSectionStore.LAYER_COUNT
                || axisMid.length != TerrainSectionStore.LAYER_COUNT
                || generalMid.length != TerrainSectionStore.LAYER_COUNT
                || generalAux.length != TerrainSectionStore.LAYER_COUNT
                || axisMidBlock.length != TerrainSectionStore.LAYER_COUNT
                || generalMidBlock.length != TerrainSectionStore.LAYER_COUNT) {
            throw new IllegalArgumentException("raw geometry is per-layer ("
                    + TerrainSectionStore.LAYER_COUNT + " layers)");
        }
        int translucent = TerrainSectionStore.LAYER_TRANSLUCENT;
        if (generalWords != null && preparedTranslucent.centroids().length
                != (axisCounts[translucent] + generalCounts[translucent]) * 3) {
            throw new IllegalArgumentException("packed raw requires three centroid coordinates per translucent quad");
        }
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            if (axisCounts[layer] < 0 || generalCounts[layer] < 0
                    || axisWords[layer].length < axisCounts[layer] * 4
                    || (generalWords == null
                            ? generalPositions[layer].length < generalCounts[layer] * 12
                                    || generalMeta[layer].length < generalCounts[layer] * 9
                            : generalWords[layer].length < generalCounts[layer] * GeneralQuad.WORD_COUNT)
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
     * Whether the carrier holds a per-corner light column: every layer's arrays are
     * empty in the produced-none shape, and the constructor's length rule guarantees
     * any other shape is complete (two words per quad in every layer).
     */
    public boolean hasCornerLight() {
        for (int layer = 0; layer < TerrainSectionStore.LAYER_COUNT; layer++) {
            if (axisLight[layer].length != 0 || generalLight[layer].length != 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * The auxiliary column in the store's shape: every axis quad's id in layer order, then
     * every general quad's - the corner-light column's numbering - or an empty array when
     * the mesh ran without one. The one allocation the raw path still makes per upload,
     * matching what the list path's {@code auxColumn()} did.
     */
    public short[] concatenatedAux() {
        if (!auxEnabled) {
            return EmptyColumns.SHORTS;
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
            return EmptyColumns.INTS;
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
            return EmptyColumns.FLOATS;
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
