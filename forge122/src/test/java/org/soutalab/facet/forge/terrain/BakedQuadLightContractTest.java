package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A quad's baked lightmap light reaches the terrain mesh, as Forge's light pipeline uses it:
 * per vertex and per channel the brighter of the baked light and the world light
 * ({@code VertexLighterFlat.processQuad}). CTM bakes its emissive texture layers this way
 * ({@code Quad.setLight} / {@code rebake}: block and sky level times {@code 32 / 65535} in the
 * lightmap element, the same value at all four corners); Chisel's factory, laboratory and futura
 * blocks glow at night through it, and were drawn at the world light alone.
 */
class BakedQuadLightContractTest {

    private static final float[][] POSITIONS = {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};

    /** Forge's packed short of a lightmap float, as {@code LightUtil.pack} writes a SHORT. */
    private static int packShort(float value) {
        return (int) (value * 32767.0f) & 0xFFFF;
    }

    /** A quad in {@link DefaultVertexFormats#BLOCK} (7 ints a corner, lightmap last) with CTM's encoding. */
    private static BakedQuad blockFormatQuad(int blockLevel, int skyLevel) {
        int[] data = new int[28];
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(POSITIONS[c][0]);
            data[base + 1] = Float.floatToRawIntBits(POSITIONS[c][1]);
            data[base + 2] = Float.floatToRawIntBits(POSITIONS[c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(0.0f);
            data[base + 5] = Float.floatToRawIntBits(0.0f);
            data[base + 6] = packShort(blockLevel * 32.0f / 65535.0f)
                    | (packShort(skyLevel * 32.0f / 65535.0f) << 16);
        }
        TextureAtlasSprite sprite = new TextureAtlasSprite("chisel:blocks/futura/glow") {
        };
        return new BakedQuad(data, -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
    }

    @Test
    void ctmFullBlockLightIsRead() {
        int packed = ForgeBlockFaceData.bakedLight(blockFormatQuad(15, 0));
        assertEquals(15, BlockFaceData.bakedBlockLight(packed));
        assertEquals(0, BlockFaceData.bakedSkyLight(packed));
    }

    @Test
    void everyLevelSurvivesTheRoundTrip() {
        for (int level = 0; level <= 15; level++) {
            int packed = ForgeBlockFaceData.bakedLight(blockFormatQuad(level, 15 - level));
            assertEquals(level, BlockFaceData.bakedBlockLight(packed), "block " + level);
            assertEquals(15 - level, BlockFaceData.bakedSkyLight(packed), "sky " + (15 - level));
        }
    }

    @Test
    void outOfRangeBakedLevelsClampInsteadOfWrapping() {
        // The CTM seat feeds raw mod ints into packBakedLight; masking them
        // wrapped 16 to dark and -1 to full bright.
        int packed = BlockFaceData.packBakedLight(16, -1);
        assertEquals(15, BlockFaceData.bakedBlockLight(packed),
                "a block level above 15 clamps to 15, not wraps to 0");
        assertEquals(0, BlockFaceData.bakedSkyLight(packed),
                "a negative sky level clamps to 0, not wraps to 15");
        int packed2 = BlockFaceData.packBakedLight(-3, 255);
        assertEquals(0, BlockFaceData.bakedBlockLight(packed2));
        assertEquals(15, BlockFaceData.bakedSkyLight(packed2));
    }

    @Test
    void aQuadWithoutALightElementOrLightCarriesNone() {
        int[] itemData = new int[28];
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/stone") {
        };
        BakedQuad item = new BakedQuad(itemData, -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.ITEM);
        assertEquals(0, ForgeBlockFaceData.bakedLight(item));
        assertEquals(0, ForgeBlockFaceData.bakedLight(blockFormatQuad(0, 0)));
        assertFalse(ForgeBlockFaceData.anyBakedLight(List.of(item, blockFormatQuad(0, 0))));
        assertTrue(ForgeBlockFaceData.anyBakedLight(List.of(item, blockFormatQuad(15, 0))));
    }

    @Test
    void cornerFieldsTakeTheBrighterChannelAndKeepTheirOcclusion() {
        // Fields: sky sum | block sum << 6 | ao << 12 (SectionMesher.cornerLightField).
        int dark = 8 | (0 << 6) | (11 << 12);
        int lit = 8 | (52 << 6) | (11 << 12);
        int[] fields = {dark, lit, dark, lit};
        SectionMesher.applyBakedLight(fields, BlockFaceData.packBakedLight(15, 0));
        int expected = 8 | (60 << 6) | (11 << 12);
        assertArrayEquals(new int[] {expected, expected, expected, expected}, fields);

        int[] untouched = {dark, lit, dark, lit};
        SectionMesher.applyBakedLight(untouched, 0);
        assertArrayEquals(new int[] {dark, lit, dark, lit}, untouched);
    }

    @Test
    void aBakedLightQuadInTheDarkIsMeshedLit() {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        stub.rows[SectionMesherTest.MODEL].quadBakedLight = new int[] {BlockFaceData.packBakedLight(15, 0)};
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 0);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        SectionMesherTest.set(snap, 3, 4, 5, SectionMesherTest.MODEL);

        MeshBuffers out = SectionMesherTest.mesh(snap, stub, MesherOptions.PACK_OFF);

        assertEquals(1, out.generalTotal());
        GeneralQuad quad = out.generalQuad(TerrainLayer.SOLID.ordinal(), 0);
        assertEquals(15 * 17, (quad.lightWord() >>> 8) & 0xFF, "block light 15 from the baked light");
        assertEquals(0, quad.lightWord() & 0xFF, "the sky stays dark");
        for (int which = 0; which < 2; which++) {
            int pair = out.generalCornerLight(TerrainLayer.SOLID.ordinal(), 0, which);
            for (int half = 0; half < 2; half++) {
                int field = (pair >>> (16 * half)) & 0xFFFF;
                assertEquals(60, (field >> 6) & 0x3F, "corner block light sum at full level");
            }
        }
    }
}
