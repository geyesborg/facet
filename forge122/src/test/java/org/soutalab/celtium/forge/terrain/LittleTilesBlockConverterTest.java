package org.soutalab.celtium.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.GeneralQuad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The form-A converter's contract (COMPAT-LT-FORMA-IMPL-2026-11-30): synthetic BLOCK
 * cache bytes in, general quads out. The byte layout pinned here is the one read from
 * the originals - colour int ABGR (red in bits 0-7, what {@code
 * BufferBuilder.putColorRGBA} writes little-endian), lightmap shorts in (block, sky)
 * order at {@code level << 4}. The discriminator probe re-reads the lightmap half
 * against a real cache before landing; the shape (counts, positions, UV localisation,
 * tint/AO split, corner fields) is fixed here regardless.
 */
class LittleTilesBlockConverterTest {

    private static final int WHITE = 0xFFFFFFFF;

    private static TextureAtlasSprite sprite(String name, float minU, float minV,
                                               float maxU, float maxV) {
        return new TextureAtlasSprite(name) {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }

            @Override
            public float getMaxU() {
                return maxU;
            }

            @Override
            public float getMaxV() {
                return maxV;
            }
        };
    }

    private static AtlasSpriteIndex indexWith(TextureAtlasSprite sprite) {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        index.indexFor(sprite);
        return index;
    }

    /** Writes one BLOCK vertex (28 bytes) at vertex index {@code i}. */
    private static void vertex(ByteBuffer buf, int i, float x, float y, float z,
                               int color, float u, float v, int blockShort, int skyShort) {
        int base = i * LittleTilesBlockConverter.VERTEX_BYTES;
        buf.putFloat(base, x);
        buf.putFloat(base + 4, y);
        buf.putFloat(base + 8, z);
        buf.putInt(base + 12, color);
        buf.putFloat(base + 16, u);
        buf.putFloat(base + 20, v);
        buf.putShort(base + 24, (short) blockShort);
        buf.putShort(base + 26, (short) skyShort);
    }

    private static ByteBuffer buffer(int vertices) {
        ByteBuffer buf = ByteBuffer.allocate(vertices * LittleTilesBlockConverter.VERTEX_BYTES);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        return buf;
    }

    private static int abgr(int r, int g, int b) {
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    @Test
    void layerMapping() {
        assertEquals(TerrainLayer.SOLID.ordinal(), LittleTilesBlockConverter.facetLayer(0));
        assertEquals(TerrainLayer.CUTOUT.ordinal(), LittleTilesBlockConverter.facetLayer(1));
        assertEquals(TerrainLayer.CUTOUT.ordinal(), LittleTilesBlockConverter.facetLayer(2));
        assertEquals(TerrainLayer.TRANSLUCENT.ordinal(), LittleTilesBlockConverter.facetLayer(3));
        assertEquals(-1, LittleTilesBlockConverter.facetLayer(4));
    }

    @Test
    void flatWhiteQuadConvertsExactly() {
        TextureAtlasSprite sprite = sprite("test:quad", 0.25f, 0.25f, 0.5f, 0.5f);
        AtlasSpriteIndex index = indexWith(sprite);
        ByteBuffer buf = buffer(4);
        // Up face at y=1, corners wound so the geometric normal is +Y.
        vertex(buf, 0, 0, 1, 0, WHITE, 0.25f, 0.25f, 0, 240);
        vertex(buf, 1, 0, 1, 1, WHITE, 0.25f, 0.5f, 0, 240);
        vertex(buf, 2, 1, 1, 1, WHITE, 0.5f, 0.5f, 0, 240);
        vertex(buf, 3, 1, 1, 0, WHITE, 0.5f, 0.25f, 0, 240);
        MeshBuffers out = new MeshBuffers();
        LittleTilesBlockConverter.Stats stats = new LittleTilesBlockConverter.Stats();
        LittleTilesBlockConverter.append(buf, 4, TerrainLayer.SOLID.ordinal(),
                0, 0, 0, index, out, stats);

        assertEquals(1, stats.quads);
        assertEquals(0, stats.spriteMisses);
        assertEquals(1, out.generalCount(TerrainLayer.SOLID.ordinal()));
        GeneralQuad quad = out.generalQuad(TerrainLayer.SOLID.ordinal(), 0);
        assertEquals(1, quad.textureIndex());
        assertEquals(15 * 17, quad.lightWord(), "sky 15, block 0");
        assertEquals(0, quad.flags(), "white carries no tint");
        assertEquals(GeneralQuad.NO_SHADE, quad.shade());
        assertEquals(GeneralQuad.packNormal(0, 1, 0), quad.normalPacked());
        for (int c = 0; c < 4; c++) {
            assertEquals(GeneralQuad.FULL_SPRITE_UV_PACKED[c], quad.uvPacked(c),
                    "corner " + c + " localises to the sprite corner");
        }
        int flatField = (15 * 4) | (15 << 12);
        assertEquals(flatField | (flatField << 16),
                out.generalCornerLight(TerrainLayer.SOLID.ordinal(), 0, 0));
        assertEquals(flatField | (flatField << 16),
                out.generalCornerLight(TerrainLayer.SOLID.ordinal(), 0, 1));
        float[] positions = out.generalPositions(TerrainLayer.SOLID.ordinal());
        assertEquals(0.0f, positions[0]);
        assertEquals(1.0f, positions[1]);
        assertEquals(1.0f, positions[8]);
    }

    @Test
    void tintAoAndLightGradientsSplit() {
        TextureAtlasSprite sprite = sprite("test:quad", 0.25f, 0.25f, 0.5f, 0.5f);
        AtlasSpriteIndex index = indexWith(sprite);
        ByteBuffer buf = buffer(4);
        int full = abgr(200, 100, 50);
        int half = abgr(100, 50, 25);
        int quarter = abgr(50, 25, 12);
        vertex(buf, 0, 0, 1, 0, full, 0.3f, 0.3f, 48, 240);
        vertex(buf, 1, 0, 1, 1, half, 0.3f, 0.4f, 48, 192);
        vertex(buf, 2, 1, 1, 1, full, 0.4f, 0.4f, 48, 144);
        vertex(buf, 3, 1, 1, 0, quarter, 0.4f, 0.3f, 48, 96);
        MeshBuffers out = new MeshBuffers();
        LittleTilesBlockConverter.Stats stats = new LittleTilesBlockConverter.Stats();
        LittleTilesBlockConverter.append(buf, 4, TerrainLayer.SOLID.ordinal(),
                0, 0, 0, index, out, stats);

        GeneralQuad quad = out.generalQuad(TerrainLayer.SOLID.ordinal(), 0);
        assertEquals(SectionMesher.tintFlags((200 << 16) | (100 << 8) | 50), quad.flags(),
                "tint is the per-channel maximum (the un-AO'd corner)");
        assertEquals((10 * 17) | ((3 * 17) << 8), quad.lightWord(),
                "light word averages the corners: sky (15+12+9+6)/4=10, block 3");
        int layer = TerrainLayer.SOLID.ordinal();
        int field0 = (15 * 4) | ((3 * 4) << 6) | (15 << 12);
        int field1 = (12 * 4) | ((3 * 4) << 6) | (8 << 12);
        int field2 = (9 * 4) | ((3 * 4) << 6) | (15 << 12);
        int field3 = (6 * 4) | ((3 * 4) << 6) | (4 << 12);
        assertEquals(field0 | (field1 << 16), out.generalCornerLight(layer, 0, 0));
        assertEquals(field2 | (field3 << 16), out.generalCornerLight(layer, 0, 1));
    }

    @Test
    void spriteMissFallsBackToIndexZeroAndCounts() {
        AtlasSpriteIndex index = indexWith(sprite("test:quad", 0.25f, 0.25f, 0.5f, 0.5f));
        ByteBuffer buf = buffer(4);
        for (int c = 0; c < 4; c++) {
            vertex(buf, c, c & 1, 1, (c >> 1) & 1, WHITE, 0.9f, 0.9f, 0, 240);
        }
        MeshBuffers out = new MeshBuffers();
        LittleTilesBlockConverter.Stats stats = new LittleTilesBlockConverter.Stats();
        LittleTilesBlockConverter.append(buf, 4, TerrainLayer.CUTOUT.ordinal(),
                0, 0, 0, index, out, stats);
        assertEquals(1, stats.quads);
        assertEquals(1, stats.spriteMisses);
        GeneralQuad quad = out.generalQuad(TerrainLayer.CUTOUT.ordinal(), 0);
        assertEquals(0, quad.textureIndex());
        assertEquals(GeneralQuad.FULL_SPRITE_UV_PACKED[0], quad.uvPacked(0));
    }

    @Test
    void offsetsTranslateAndTrailingVerticesAreIgnored() {
        AtlasSpriteIndex index = indexWith(sprite("test:quad", 0.25f, 0.25f, 0.5f, 0.5f));
        ByteBuffer buf = buffer(6);
        for (int c = 0; c < 6; c++) {
            vertex(buf, c, 0, 0, 0, WHITE, 0.3f, 0.3f, 0, 240);
        }
        MeshBuffers out = new MeshBuffers();
        LittleTilesBlockConverter.Stats stats = new LittleTilesBlockConverter.Stats();
        LittleTilesBlockConverter.append(buf, 6, TerrainLayer.SOLID.ordinal(),
                2.5f, -1.0f, 4.0f, index, out, stats);
        assertEquals(1, stats.quads, "six vertices hold one complete quad");
        float[] positions = out.generalPositions(TerrainLayer.SOLID.ordinal());
        assertEquals(2.5f, positions[0]);
        assertEquals(-1.0f, positions[1]);
        assertEquals(4.0f, positions[2]);
    }
}
