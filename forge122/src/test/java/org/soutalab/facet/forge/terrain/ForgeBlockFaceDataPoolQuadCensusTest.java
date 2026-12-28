package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pool-door census pins (R-143): {@code FACET_POOL_QUAD_CENSUS} reads every
 * quad offered to the general pool in the quad's own terms - vertex format,
 * declared sprite, UV readability, correction candidacy - because the belt
 * census legs kept measuring {@code candidates=0} while three diagnosis lanes
 * inferred three different belt-quad shapes from downstream readings. These
 * pins fix the census' own classification: a quad the correction takes is
 * {@code flagged}, a quad appendQuad refuses is {@code rejected}, and every
 * other appended quad is {@code plain} - above all the shape the correction
 * passes in silence (a usable declared sprite, the missing-texture sprite
 * included, whose rectangle the quad's UVs satisfy), which must still be
 * counted here with its sprite named.
 */
class ForgeBlockFaceDataPoolQuadCensusTest {

    private static final float[][] POSITIONS = {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};

    private static TextureAtlasSprite spriteAt(String name, int originX, int originY) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, originX, originY, false);
        return sprite;
    }

    /** The sprite rect's corners in append order: (minU,minV), (minU,maxV), (maxU,maxV), (maxU,minV). */
    private static float[][] corners(TextureAtlasSprite sprite) {
        return new float[][]{
                {sprite.getMinU(), sprite.getMinV()},
                {sprite.getMinU(), sprite.getMaxV()},
                {sprite.getMaxU(), sprite.getMaxV()},
                {sprite.getMaxU(), sprite.getMinV()}};
    }

    /** An ITEM-format quad (7 ints per corner) with FLOAT UVs on the given sprite's rect. */
    private static BakedQuad itemQuad(TextureAtlasSprite sprite, TextureAtlasSprite uvSource) {
        float[][] uv = corners(uvSource);
        int[] data = new int[28];
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(POSITIONS[c][0]);
            data[base + 1] = Float.floatToRawIntBits(POSITIONS[c][1]);
            data[base + 2] = Float.floatToRawIntBits(POSITIONS[c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(uv[c][0]);
            data[base + 5] = Float.floatToRawIntBits(uv[c][1]);
            data[base + 6] = 127 << 8;
        }
        return new BakedQuad(data, -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.ITEM);
    }

    /** ITEM's layout with the FLOAT UV element replaced by a SHORT one (6 ints per corner). */
    private static VertexFormat shortUvFormat() {
        return new VertexFormat()
                .addElement(DefaultVertexFormats.POSITION_3F)
                .addElement(DefaultVertexFormats.COLOR_4UB)
                .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.SHORT,
                        VertexFormatElement.EnumUsage.UV, 2))
                .addElement(DefaultVertexFormats.NORMAL_3B)
                .addElement(DefaultVertexFormats.PADDING_1B);
    }

    private static int packShort(float value) {
        return Math.round(value * 32767.0f) & 0xFFFF;
    }

    private static BakedQuad shortUvQuad(TextureAtlasSprite sprite, TextureAtlasSprite uvSource) {
        float[][] uv = corners(uvSource);
        int[] data = new int[24];
        for (int c = 0; c < 4; c++) {
            int base = c * 6;
            data[base] = Float.floatToRawIntBits(POSITIONS[c][0]);
            data[base + 1] = Float.floatToRawIntBits(POSITIONS[c][1]);
            data[base + 2] = Float.floatToRawIntBits(POSITIONS[c][2]);
            data[base + 3] = -1;
            data[base + 4] = packShort(uv[c][0]) | (packShort(uv[c][1]) << 16);
            data[base + 5] = 127 << 8;
        }
        return new BakedQuad(data, -1, EnumFacing.UP, sprite, true, shortUvFormat());
    }

    /** A format with no UV element at all (5 ints per corner). */
    private static VertexFormat noUvFormat() {
        return new VertexFormat()
                .addElement(DefaultVertexFormats.POSITION_3F)
                .addElement(DefaultVertexFormats.COLOR_4UB)
                .addElement(DefaultVertexFormats.NORMAL_3B)
                .addElement(DefaultVertexFormats.PADDING_1B);
    }

    private static BakedQuad noUvQuad(TextureAtlasSprite sprite) {
        int[] data = new int[20];
        for (int c = 0; c < 4; c++) {
            int base = c * 5;
            data[base] = Float.floatToRawIntBits(POSITIONS[c][0]);
            data[base + 1] = Float.floatToRawIntBits(POSITIONS[c][1]);
            data[base + 2] = Float.floatToRawIntBits(POSITIONS[c][2]);
            data[base + 3] = -1;
            data[base + 4] = 127 << 8;
        }
        return new BakedQuad(data, -1, EnumFacing.UP, sprite, true, noUvFormat());
    }

    /** The pool lists of one append, with the sprite index on a 1024 atlas. */
    private static final class Pool {
        final AtlasSpriteIndex sprites = new AtlasSpriteIndex();
        final FloatArrayList positions = new FloatArrayList();
        final IntArrayList meta = new IntArrayList();
        final IntArrayList uvs = new IntArrayList();
        final FloatArrayList atlasUvs = new FloatArrayList();
        final IntArrayList needsCorrection = new IntArrayList();
        final ByteArrayList cullFaces = new ByteArrayList();
        final ByteArrayList layerFaces = new ByteArrayList();

        Pool() {
            sprites.setAtlasSize(1024, 1024);
        }

        boolean append(BakedQuad quad) {
            return ForgeBlockFaceData.appendQuad(positions, meta, uvs, atlasUvs,
                    needsCorrection, sprites, quad, cullFaces, -1, layerFaces);
        }
    }

    /** The single census key a one-quad pool must produce, asserted in full. */
    private static String onlyKey(Map<String, Integer> snapshot) {
        assertEquals(1, snapshot.size(), "expected exactly one signature: " + snapshot);
        return snapshot.keySet().iterator().next();
    }

    @Test
    void nullSpriteItemQuadIsFlaggedWithFloatUvSignature() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite belt = spriteAt("immersiveengineering:blocks/conveyor", 256, 512);
        assertTrue(pool.append(itemQuad(null, belt)));
        Map<String, Integer> snapshot = ForgeBlockFaceData.poolQuadCensusSnapshot();
        String key = onlyKey(snapshot);
        assertEquals(1, snapshot.get(key));
        assertTrue(key.startsWith("flagged sprite=<null> fmt="), key);
        assertTrue(key.contains("UV[0]:FLOATx2"), key);
    }

    @Test
    void usableSpriteQuadWithInsideUvsIsPlain() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite stone = spriteAt("minecraft:blocks/stone", 0, 0);
        assertTrue(pool.append(itemQuad(stone, stone)));
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("plain sprite=minecraft:blocks/stone fmt="), key);
    }

    @Test
    void missingnoSpriteQuadWithInsideUvsIsPlainAndNamed() {
        // The shape the correction passes in silence and the belt presented as:
        // the declared sprite is the missing-texture sprite itself - usable,
        // with a real rectangle the quad's UVs satisfy - so no gate ever
        // fires. The census must still count the quad, with the sprite named.
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite missingno = spriteAt("missingno", 512, 256);
        assertTrue(pool.append(itemQuad(missingno, missingno)));
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("plain sprite=missingno fmt="), key);
    }

    @Test
    void shortUvQuadWithOwnSpriteIsPlainAndNamesShortInSignature() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite belt = spriteAt("immersiveengineering:blocks/conveyor", 256, 512);
        assertTrue(pool.append(shortUvQuad(belt, belt)));
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("plain sprite=immersiveengineering:blocks/conveyor fmt="), key);
        assertTrue(key.contains("UV[0]:SHORTx2"), key);
    }

    @Test
    void noUvQuadWithUsableSpriteIsPlainNotSilent() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite stone = spriteAt("minecraft:blocks/stone", 0, 0);
        assertTrue(pool.append(noUvQuad(stone)));
        assertTrue(pool.needsCorrection.isEmpty());
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("plain sprite=minecraft:blocks/stone fmt="), key);
    }

    @Test
    void noUvQuadWithNullSpriteIsFlagged() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        assertTrue(pool.append(noUvQuad(null)));
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("flagged sprite=<null> fmt="), key);
    }

    @Test
    void mixedUvAndNoUvQuadsKeepFreshCornerUvsAcrossAppends() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        TextureAtlasSprite stone = spriteAt("minecraft:blocks/stone", 0, 0);
        TextureAtlasSprite belt = spriteAt("immersiveengineering:blocks/conveyor", 256, 512);

        assertTrue(pool.append(itemQuad(stone, stone)));
        assertTrue(pool.append(noUvQuad(stone)));
        assertTrue(pool.append(itemQuad(belt, belt)));

        assertEquals(24, pool.atlasUvs.size());
        float[][] stoneCorners = corners(stone);
        for (int c = 0; c < 4; c++) {
            assertEquals(stoneCorners[c][0], pool.atlasUvs.getFloat(c * 2), 0.0f);
            assertEquals(stoneCorners[c][1], pool.atlasUvs.getFloat(c * 2 + 1), 0.0f);
        }
        for (int i = 8; i < 16; i++) {
            assertTrue(Float.isNaN(pool.atlasUvs.getFloat(i)));
        }
        float[][] beltCorners = corners(belt);
        for (int c = 0; c < 4; c++) {
            assertEquals(beltCorners[c][0], pool.atlasUvs.getFloat(16 + c * 2), 0.0f);
            assertEquals(beltCorners[c][1], pool.atlasUvs.getFloat(16 + c * 2 + 1), 0.0f);
        }
        assertEquals(12, pool.uvs.size());
        for (int q = 0; q < 3; q++) {
            for (int c = 0; c < 4; c++) {
                assertEquals(GeneralQuad.fullSpriteUvPacked(c), pool.uvs.getInt(q * 4 + c));
            }
        }
    }

    @Test
    void quadWithoutFloatPositionIsRejectedAndCounted() {
        ForgeBlockFaceData.resetPoolQuadCensus();
        Pool pool = new Pool();
        VertexFormat format = new VertexFormat()
                .addElement(DefaultVertexFormats.COLOR_4UB)
                .addElement(DefaultVertexFormats.TEX_2F);
        int[] data = new int[12];
        BakedQuad quad = new BakedQuad(data, -1, EnumFacing.UP, null, true, format);
        assertFalse(pool.append(quad));
        String key = onlyKey(ForgeBlockFaceData.poolQuadCensusSnapshot());
        assertTrue(key.startsWith("rejected sprite=<null> fmt="), key);
    }
}
