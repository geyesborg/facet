package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Converts LittleTiles' per-tile-entity render-buffer cache bytes into Facet general quads
 * (form A of COMPAT-LT-FORMA-IMPL-2026-11-30: the section build consumes the cache LT's own
 * {@code RenderingThread} built, instead of the vanilla chunk upload LT's transformer used
 * to merge into - a path Facet's full replacement removed).
 *
 * <p>The cache holds {@code DefaultVertexFormats.BLOCK} vertices (28 bytes: position 3f,
 * colour 4ub, UV 2f, lightmap 2s), four per quad, positions relative to the origin the
 * adapter names through the {@code off*} arguments. The conversion is a pure function of
 * the bytes plus the sprite index, so the contract test can pin its shape without a game.
 *
 * <p>Two decodings carry the format knowledge, each isolated so a correction lands in one
 * place:
 * <ul>
 *   <li><b>Colour</b> - the colour int is ABGR as an int value (red in bits 0-7): that is
 *   what {@code BufferBuilder.putColorRGBA} writes on a little-endian platform (SRG
 *   func_178972_a: {@code 0xFF000000 | blue<<16 | green<<8 | red}). CreativeCore multiplies
 *   both AO and the diffuse shade into this colour and never touches the lightmap shorts,
 *   so the record's tint/shade/AO split is recovered as: tint = per-channel maximum over
 *   the four corners (the least AO-darkened estimate of tint&times;diffuse), shade = 255,
 *   and each corner's AO step from its luminance ratio to the tint's. A flat-lit quad
 *   converts exactly (tint = its colour, AO step 15 everywhere).</li>
 *   <li><b>Lightmap</b> - two shorts per vertex in (block, sky) element order, each holding
 *   {@code level << 4} (the vanilla lightmap texcoord scale, full sky = 240). The
 *   discriminator probe dumps raw shorts from a real cache; if the dump disagrees, only
 *   {@link #lightLevel} and the element order in {@link #append} change.</li>
 * </ul>
 *
 * <p>No facing culling is added: LT's own build already culled, exactly as the vanilla
 * presentation this replaces did.
 */
public final class LittleTilesBlockConverter {

    /** Bytes per BLOCK vertex. */
    public static final int VERTEX_BYTES = 28;
    private static final int COLOR_BYTE_OFFSET = 12;
    private static final int UV_BYTE_OFFSET = 16;
    private static final int LIGHTMAP_BYTE_OFFSET = 24;

    /** Conversion outcome counters, drained by the adapter into its census. */
    public static final class Stats {
        public int quads;
        public int spriteMisses;
    }

    private LittleTilesBlockConverter() {
    }

    /**
     * Maps an LT {@code BlockRenderLayer} ordinal (SOLID 0, CUTOUT_MIPPED 1, CUTOUT 2,
     * TRANSLUCENT 3) to a Facet {@link TerrainLayer} ordinal: both cutout variants share
     * the one cutout bucket.
     */
    public static int facetLayer(int ltLayerOrdinal) {
        switch (ltLayerOrdinal) {
            case 0:
                return TerrainLayer.SOLID.ordinal();
            case 1:
            case 2:
                return TerrainLayer.CUTOUT.ordinal();
            case 3:
                return TerrainLayer.TRANSLUCENT.ordinal();
            default:
                return -1;
        }
    }

    /** One lightmap short to a 0..15 light level. */
    static int lightLevel(short raw) {
        int level = Math.round((raw & 0xFFFF) / 16.0f);
        return level < 0 ? 0 : Math.min(level, 15);
    }

    /**
     * Appends every complete quad in {@code blockBytes} (exactly {@code vertexCount}
     * vertices are read) to {@code out} on {@code facetLayer}, translating positions by
     * ({@code offX}, {@code offY}, {@code offZ}).
     */
    public static void append(ByteBuffer blockBytes, int vertexCount, int facetLayer,
                              float offX, float offY, float offZ,
                              AtlasSpriteIndex sprites, MeshBuffers out, Stats stats) {
        ByteBuffer in = blockBytes.duplicate();
        in.order(ByteOrder.LITTLE_ENDIAN);
        int quads = vertexCount / 4;
        float[] positions = new float[12];
        int[] uvPacked = new int[4];
        float[] us = new float[4];
        float[] vs = new float[4];
        int[] reds = new int[4];
        int[] greens = new int[4];
        int[] blues = new int[4];
        int[] sky = new int[4];
        int[] block = new int[4];
        for (int q = 0; q < quads; q++) {
            int base = q * 4 * VERTEX_BYTES;
            for (int c = 0; c < 4; c++) {
                int v = base + c * VERTEX_BYTES;
                positions[c * 3] = in.getFloat(v) + offX;
                positions[c * 3 + 1] = in.getFloat(v + 4) + offY;
                positions[c * 3 + 2] = in.getFloat(v + 8) + offZ;
                int color = in.getInt(v + COLOR_BYTE_OFFSET);
                reds[c] = color & 0xFF;
                greens[c] = (color >>> 8) & 0xFF;
                blues[c] = (color >>> 16) & 0xFF;
                us[c] = in.getFloat(v + UV_BYTE_OFFSET);
                vs[c] = in.getFloat(v + UV_BYTE_OFFSET + 4);
                block[c] = lightLevel(in.getShort(v + LIGHTMAP_BYTE_OFFSET));
                sky[c] = lightLevel(in.getShort(v + LIGHTMAP_BYTE_OFFSET + 2));
            }
            // Texture: the quad's UV centroid names the sprite; a miss keeps the quad
            // visible on sprite 0 (the missing texture) and is counted, never dropped.
            float centroidU = (us[0] + us[1] + us[2] + us[3]) * 0.25f;
            float centroidV = (vs[0] + vs[1] + vs[2] + vs[3]) * 0.25f;
            TextureAtlasSprite sprite = sprites.spriteContaining(centroidU, centroidV);
            int textureIndex;
            if (sprite == null) {
                textureIndex = 0;
                stats.spriteMisses++;
                for (int c = 0; c < 4; c++) {
                    uvPacked[c] = GeneralQuad.FULL_SPRITE_UV_PACKED[c];
                }
            } else {
                textureIndex = sprites.indexFor(sprite);
                float du = sprite.getMaxU() - sprite.getMinU();
                float dv = sprite.getMaxV() - sprite.getMinV();
                for (int c = 0; c < 4; c++) {
                    uvPacked[c] = GeneralQuad.packUv(
                            du > 0.0f ? (us[c] - sprite.getMinU()) / du : 0.0f,
                            dv > 0.0f ? (vs[c] - sprite.getMinV()) / dv : 0.0f);
                }
            }
            // Colour split: tint from the per-channel maxima, per-corner AO steps from
            // each corner's luminance ratio against the tint's luminance.
            int tintR = Math.max(Math.max(reds[0], reds[1]), Math.max(reds[2], reds[3]));
            int tintG = Math.max(Math.max(greens[0], greens[1]), Math.max(greens[2], greens[3]));
            int tintB = Math.max(Math.max(blues[0], blues[1]), Math.max(blues[2], blues[3]));
            int flags = 0;
            if (tintR != 255 || tintG != 255 || tintB != 255) {
                flags = SectionMesher.tintFlags((tintR << 16) | (tintG << 8) | tintB);
            }
            float tintLum = luminance(tintR, tintG, tintB);
            int[] cornerFields = new int[4];
            int skySum = 0;
            int blockSum = 0;
            for (int c = 0; c < 4; c++) {
                int aoStep = 15;
                if (tintLum > 0.0f) {
                    float ratio = luminance(reds[c], greens[c], blues[c]) / tintLum;
                    aoStep = Math.round(15.0f * Math.min(ratio, 1.0f));
                }
                cornerFields[c] = (sky[c] * 4) | ((block[c] * 4) << 6) | (aoStep << 12);
                skySum += sky[c];
                blockSum += block[c];
            }
            int lightWord = ((skySum / 4) * 17) | (((blockSum / 4) * 17) << 8);
            int normalPacked = geometricNormal(positions);
            // mc_midTexCoord (Q8): the centroid of the quad's own atlas UVs, already the
            // average of its four corners - computed from the original quad, as ruled.
            // mc_Entity / at_midBlock: this converter works from baked tile bytes and
            // holds neither the block state nor the block origin, so the quad takes the
            // defined fallbacks (entity -1, the neutral mid-block) through the
            // no-column add form - the same values a section without those columns
            // reads, never garbage.
            out.addGeneralQuad(facetLayer, positions, textureIndex, lightWord, normalPacked,
                    flags, uvPacked, GeneralQuad.NO_SHADE,
                    cornerFields[0] | (cornerFields[1] << 16),
                    cornerFields[2] | (cornerFields[3] << 16), centroidU, centroidV);
            stats.quads++;
        }
    }

    private static float luminance(int r, int g, int b) {
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    /** The quad's geometric normal from corners 0, 1, 3 (the BLOCK bytes carry no normal). */
    private static int geometricNormal(float[] p) {
        float ax = p[3] - p[0];
        float ay = p[4] - p[1];
        float az = p[5] - p[2];
        float bx = p[9] - p[0];
        float by = p[10] - p[1];
        float bz = p[11] - p[2];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0e-9f) {
            return GeneralQuad.packNormal(0.0f, 1.0f, 0.0f);
        }
        return GeneralQuad.packNormal(nx / len, ny / len, nz / len);
    }
}
