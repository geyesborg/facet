package org.soutalab.facet.forge.terrain;

import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.util.Arrays;

/**
 * The reusable output of one section mesh: axis quads and general quads, each grouped by layer
 * (SOLID, CUTOUT, TRANSLUCENT in that order) so the section store can lay a section's quads down
 * as one contiguous, layer-ordered range per slab. Buffers grow to the largest section seen and
 * are then reused for every later build - a mesher worker owns one instance and allocates
 * nothing per section once warm.
 * <p>
 * Axis quads are stored as their four packed words. When the mesh ran with an auxiliary column
 * (a pack asked for {@code mc_Entity}), a parallel {@code short} per axis quad is stored in the
 * matching {@code aux} arrays; otherwise they stay empty. General quads are stored raw (12
 * position floats + texture/light/normal/flags + 4 packed UV words + the baked shade word,
 * the 84 B contract) and materialise as {@link GeneralQuad} only on demand - the store writes
 * them into slab segments straight from these arrays.
 * <p>
 * Every quad of both kinds also carries its per-corner smooth light (R-107): two {@code int}s
 * holding the four corners' packed fields (corner {@code c} at word {@code c >> 1}, bits
 * {@code (c & 1) * 16}: sky sum 6 bits, block sum 6 bits, AO 4 bits - see
 * {@link SectionMesher}). The 16 B / 84 B quad records stay byte-identical; the corner light
 * travels in this parallel column and the store lays it into the slab's auxiliary space.
 * <p>
 * When the mesh ran with a mid-texcoord column (a pack asked for {@code mc_midTexCoord}),
 * every quad of both kinds also carries two {@code float}s in the {@code mid} arrays: the
 * centre of the original quad's UVs in atlas space, computed by the mesher from the face's
 * own UV data at production time (Q8 ruling, ledger D-137) - never derived later from the
 * packed quads' rectified coordinates.
 */
public final class MeshBuffers {
    private final int[][] axisWords = new int[TerrainLayer.COUNT][];
    private final int[] axisCounts = new int[TerrainLayer.COUNT];
    private final short[][] axisAux = new short[TerrainLayer.COUNT][];
    private final int[][] axisLight = new int[TerrainLayer.COUNT][];
    private final float[][] axisMid = new float[TerrainLayer.COUNT][];
    private final float[][] generalPositions = new float[TerrainLayer.COUNT][];
    private final int[][] generalMeta = new int[TerrainLayer.COUNT][];
    private final int[][] generalLight = new int[TerrainLayer.COUNT][];
    private final float[][] generalMid = new float[TerrainLayer.COUNT][];
    private final int[] generalCounts = new int[TerrainLayer.COUNT];
    private boolean auxEnabled;
    private boolean midEnabled;

    // The distinct texture indices this build's quads sample, in first-use order. The
    // animation gate's residency ledger (AnimatedTextureActivity) is fed from this set:
    // a section's sprites are known exactly here, where every quad of both kinds passes,
    // and nowhere downstream - the upload arrays carry the indices only inside the packed
    // quad words. Membership is a stamp walk (one int per index, stamped with the build's
    // serial), so noting costs one array read per quad and allocates nothing once warm.
    private int[] textureStamps = new int[256];
    private int textureStampSerial = 1;
    private int[] distinctTextures = new int[64];
    private int distinctTextureCount;

    public MeshBuffers() {
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            axisWords[layer] = new int[256 * 4];
            axisAux[layer] = new short[256];
            axisLight[layer] = new int[256 * 2];
            axisMid[layer] = new float[256 * 2];
            generalPositions[layer] = new float[256 * 12];
            generalMeta[layer] = new int[256 * 9];
            generalLight[layer] = new int[256 * 2];
            generalMid[layer] = new float[256 * 2];
        }
    }

    /**
     * Clears all counts for a new build. {@code aux} decides whether aux values are
     * recorded; {@code mid} whether mid-texcoord values are.
     */
    public void reset(boolean aux, boolean mid) {
        Arrays.fill(axisCounts, 0);
        Arrays.fill(generalCounts, 0);
        this.auxEnabled = aux;
        this.midEnabled = mid;
        distinctTextureCount = 0;
        if (++textureStampSerial == Integer.MAX_VALUE) {
            Arrays.fill(textureStamps, 0);
            textureStampSerial = 1;
        }
    }

    /** Records one quad's texture index in this build's distinct set (first use only). */
    private void noteTextureIndex(int textureIndex) {
        if (textureIndex < 0) {
            return;
        }
        if (textureIndex >= textureStamps.length) {
            int length = textureStamps.length;
            while (textureIndex >= length) {
                length *= 2;
            }
            textureStamps = Arrays.copyOf(textureStamps, length);
        }
        if (textureStamps[textureIndex] == textureStampSerial) {
            return;
        }
        textureStamps[textureIndex] = textureStampSerial;
        if (distinctTextureCount == distinctTextures.length) {
            distinctTextures = Arrays.copyOf(distinctTextures, distinctTextures.length * 2);
        }
        distinctTextures[distinctTextureCount++] = textureIndex;
    }

    /** How many distinct texture indices this build's quads sample. */
    public int distinctTextureCount() {
        return distinctTextureCount;
    }

    /** The {@code i}-th distinct texture index this build samples, in first-use order. */
    public int distinctTextureAt(int i) {
        return distinctTextures[i];
    }

    public boolean auxEnabled() {
        return auxEnabled;
    }

    public boolean midEnabled() {
        return midEnabled;
    }

    public void addAxisQuad(int layer, PackedAxisQuad quad, short aux,
                            int cornerLight0, int cornerLight1, float midU, float midV) {
        int count = axisCounts[layer];
        int needed = (count + 1) * 4;
        if (needed > axisWords[layer].length) {
            axisWords[layer] = Arrays.copyOf(axisWords[layer], axisWords[layer].length * 2);
            axisAux[layer] = Arrays.copyOf(axisAux[layer], axisAux[layer].length * 2);
            axisLight[layer] = Arrays.copyOf(axisLight[layer], axisLight[layer].length * 2);
            axisMid[layer] = Arrays.copyOf(axisMid[layer], axisMid[layer].length * 2);
        }
        int base = count * 4;
        axisWords[layer][base] = quad.word0();
        axisWords[layer][base + 1] = quad.word1();
        axisWords[layer][base + 2] = quad.word2();
        axisWords[layer][base + 3] = quad.word3();
        axisAux[layer][count] = aux;
        axisLight[layer][count * 2] = cornerLight0;
        axisLight[layer][count * 2 + 1] = cornerLight1;
        axisMid[layer][count * 2] = midU;
        axisMid[layer][count * 2 + 1] = midV;
        axisCounts[layer] = count + 1;
        noteTextureIndex(quad.textureIndex());
    }

    public void addGeneralQuad(int layer, float[] positions, int textureIndex, int lightWord,
                               int normalPacked, int flags, int[] uvPacked, int shade,
                               int cornerLight0, int cornerLight1, float midU, float midV) {
        addGeneralQuad(layer, positions, textureIndex, lightWord, normalPacked, flags, uvPacked,
                shade, GeneralQuad.NO_ALPHA, cornerLight0, cornerLight1, midU, midV);
    }

    /**
     * Adds one general quad with an explicit baked vertex-colour alpha byte (0..255), packed
     * into the shade meta word's second byte - the same packing {@link GeneralQuad} writes
     * into its shade word. Callers building geometry without a baked quad (fluids, the crack
     * overlay) use the plainer form and stay opaque, matching vanilla's own alpha for that
     * geometry.
     */
    public void addGeneralQuad(int layer, float[] positions, int textureIndex, int lightWord,
                               int normalPacked, int flags, int[] uvPacked, int shade, int alpha,
                               int cornerLight0, int cornerLight1, float midU, float midV) {
        if (shade < 0 || shade > 255 || alpha < 0 || alpha > 255) {
            throw new IllegalArgumentException(
                    "shade and alpha must be byte values 0..255: " + shade + ", " + alpha);
        }
        int count = generalCounts[layer];
        if ((count + 1) * 12 > generalPositions[layer].length) {
            generalPositions[layer] = Arrays.copyOf(generalPositions[layer], generalPositions[layer].length * 2);
            generalMeta[layer] = Arrays.copyOf(generalMeta[layer], generalMeta[layer].length * 2);
            generalLight[layer] = Arrays.copyOf(generalLight[layer], generalLight[layer].length * 2);
            generalMid[layer] = Arrays.copyOf(generalMid[layer], generalMid[layer].length * 2);
        }
        System.arraycopy(positions, 0, generalPositions[layer], count * 12, 12);
        int meta = count * 9;
        generalMeta[layer][meta] = textureIndex;
        generalMeta[layer][meta + 1] = lightWord;
        generalMeta[layer][meta + 2] = normalPacked;
        generalMeta[layer][meta + 3] = flags;
        System.arraycopy(uvPacked, 0, generalMeta[layer], meta + 4, 4);
        generalMeta[layer][meta + 8] = shade | (alpha << 8);
        generalLight[layer][count * 2] = cornerLight0;
        generalLight[layer][count * 2 + 1] = cornerLight1;
        generalMid[layer][count * 2] = midU;
        generalMid[layer][count * 2 + 1] = midV;
        generalCounts[layer] = count + 1;
        noteTextureIndex(textureIndex);
    }

    // The raw backing arrays, for the store's zero-materialisation upload path
    // (SectionGeometryRaw). The arrays are live: they grow by replacement and their counts
    // reset on the next build, so a reader must consume them synchronously and retain
    // nothing - the upload chain does exactly that before the buffers return to the pool.

    /** One layer's packed axis words: {@code axisCount(layer) * 4} valid entries. */
    public int[] axisWords(int layer) {
        return axisWords[layer];
    }

    /** One layer's auxiliary column values: {@code axisCount(layer)} valid entries. */
    public short[] axisAuxArray(int layer) {
        return axisAux[layer];
    }

    /** One layer's general-quad positions: {@code generalCount(layer) * 12} valid entries. */
    public float[] generalPositions(int layer) {
        return generalPositions[layer];
    }

    /** One layer's general-quad meta words: {@code generalCount(layer) * 9} valid entries. */
    public int[] generalMeta(int layer) {
        return generalMeta[layer];
    }

    /** One layer's axis mid-texcoord values: {@code axisCount(layer) * 2} valid entries. */
    public float[] axisMidArray(int layer) {
        return axisMid[layer];
    }

    /** One layer's general mid-texcoord values: {@code generalCount(layer) * 2} valid entries. */
    public float[] generalMidArray(int layer) {
        return generalMid[layer];
    }

    public int axisCount(int layer) {
        return axisCounts[layer];
    }

    public int axisTotal() {
        return axisCounts[0] + axisCounts[1] + axisCounts[2];
    }

    public int generalCount(int layer) {
        return generalCounts[layer];
    }

    public int generalTotal() {
        return generalCounts[0] + generalCounts[1] + generalCounts[2];
    }

    public PackedAxisQuad axisQuad(int layer, int i) {
        int base = i * 4;
        int[] words = axisWords[layer];
        return new PackedAxisQuad(words[base], words[base + 1], words[base + 2], words[base + 3]);
    }

    public short axisAux(int layer, int i) {
        return axisAux[layer][i];
    }

    /** One axis quad's packed per-corner light word ({@code which} is 0 or 1). */
    public int axisCornerLight(int layer, int i, int which) {
        return axisLight[layer][i * 2 + which];
    }

    /** One general quad's packed per-corner light word ({@code which} is 0 or 1). */
    public int generalCornerLight(int layer, int i, int which) {
        return generalLight[layer][i * 2 + which];
    }

    public GeneralQuad generalQuad(int layer, int i) {
        float[] positions = new float[12];
        System.arraycopy(generalPositions[layer], i * 12, positions, 0, 12);
        int meta = i * 9;
        int[] m = generalMeta[layer];
        int[] uvPacked = new int[4];
        System.arraycopy(m, meta + 4, uvPacked, 0, 4);
        int shadeWord = m[meta + 8];
        return new GeneralQuad(positions, m[meta], m[meta + 1], m[meta + 2], m[meta + 3], uvPacked,
                shadeWord & 0xFF, (shadeWord >>> 8) & 0xFF);
    }

    /** One layer's axis quads as a list, in emission order - the store's input shape. */
    public java.util.List<PackedAxisQuad> axisLayerList(int layer) {
        java.util.List<PackedAxisQuad> out = new java.util.ArrayList<>(axisCounts[layer]);
        for (int i = 0; i < axisCounts[layer]; i++) {
            out.add(axisQuad(layer, i));
        }
        return out;
    }

    /** One layer's general quads as a list, in emission order. */
    public java.util.List<GeneralQuad> generalLayerList(int layer) {
        java.util.List<GeneralQuad> out = new java.util.ArrayList<>(generalCounts[layer]);
        for (int i = 0; i < generalCounts[layer]; i++) {
            out.add(generalQuad(layer, i));
        }
        return out;
    }

    /**
     * The auxiliary column for the whole section: the per-quad {@code mc_Entity} ids concatenated
     * in layer order (SOLID, CUTOUT, TRANSLUCENT), matching the store's axis range layout. Empty
     * when the mesh ran without an auxiliary column.
     */
    public short[] auxColumn() {
        if (!auxEnabled) {
            return new short[0];
        }
        short[] out = new short[axisTotal()];
        int cursor = 0;
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            System.arraycopy(axisAux[layer], 0, out, cursor, axisCounts[layer]);
            cursor += axisCounts[layer];
        }
        return out;
    }

    /**
     * The mid-texcoord column for the whole section, in the store's layout: every axis
     * quad's two floats in layer order first, then every general quad's two floats in
     * layer order - (axisTotal + generalTotal) * 2 floats. Empty when the mesh ran
     * without a mid-texcoord column.
     */
    public float[] midTexCoordColumn() {
        if (!midEnabled) {
            return new float[0];
        }
        float[] out = new float[(axisTotal() + generalTotal()) * 2];
        int cursor = 0;
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            System.arraycopy(axisMid[layer], 0, out, cursor, axisCounts[layer] * 2);
            cursor += axisCounts[layer] * 2;
        }
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            System.arraycopy(generalMid[layer], 0, out, cursor, generalCounts[layer] * 2);
            cursor += generalCounts[layer] * 2;
        }
        return out;
    }

    /**
     * The per-corner light column for the whole section, in the store's layout: every axis
     * quad's two words in layer order first, then every general quad's two words in layer
     * order - (axisTotal + generalTotal) * 2 ints.
     */
    public int[] cornerLightColumn() {
        int[] out = new int[(axisTotal() + generalTotal()) * 2];
        int cursor = 0;
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            System.arraycopy(axisLight[layer], 0, out, cursor, axisCounts[layer] * 2);
            cursor += axisCounts[layer] * 2;
        }
        for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
            System.arraycopy(generalLight[layer], 0, out, cursor, generalCounts[layer] * 2);
            cursor += generalCounts[layer] * 2;
        }
        return out;
    }
}
