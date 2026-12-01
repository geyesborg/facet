package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The WATER-02 capture pins: the baked vertex-colour alpha byte (bits 24..31 of corner 0's
 * COLOR element - the top byte of the ARGB int FaceBakery composes) is captured at table
 * build and carried through the mesher's buffers into the general record, instead of the
 * terrain vertex colour's alpha being hardcoded opaque downstream.
 */
class ForgeBlockFaceDataAlphaCaptureTest {

    private static TextureAtlasSprite sprite() {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/water_still") {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, 0, 0, false);
        return sprite;
    }

    /** One quad in FaceBakery's ITEM-format layout with the same baked colour on every corner. */
    private static BakedQuad quadWithColour(int colour, EnumFacing face) {
        float[][] corners = {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}};
        int[] data = new int[28];
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(corners[c][0]);
            data[base + 1] = Float.floatToRawIntBits(corners[c][1]);
            data[base + 2] = Float.floatToRawIntBits(corners[c][2]);
            data[base + 3] = colour;
        }
        return new BakedQuad(data, -1, face, sprite(), true, DefaultVertexFormats.ITEM);
    }

    /** One quad in a format with no COLOR element (position + normal only, 4 ints per corner). */
    private static BakedQuad quadWithoutColour(EnumFacing face) {
        VertexFormat format = new VertexFormat()
                .addElement(DefaultVertexFormats.POSITION_3F)
                .addElement(DefaultVertexFormats.NORMAL_3B)
                .addElement(DefaultVertexFormats.PADDING_1B);
        int[] data = new int[16];
        return new BakedQuad(data, -1, face, sprite(), true, format);
    }

    @Test
    void faceBakeryColourCapturesOpaque() {
        // FaceBakery composes 0xFF000000 | shade: the alpha byte is 255 whatever the shade.
        assertEquals(255, ForgeBlockFaceData.bakedAlphaByte(
                quadWithColour(0xFFCCCCCC, EnumFacing.NORTH)));
        assertEquals(255, ForgeBlockFaceData.bakedAlphaByte(
                quadWithColour(-1, EnumFacing.UP)));
    }

    @Test
    void fluidColourCapturesItsAlpha() {
        // Forge's BakedFluid writes the fluid colour ARGB into the vertex colour: a
        // half-transparent fluid colour (alpha 0x80) must survive capture verbatim.
        assertEquals(0x80, ForgeBlockFaceData.bakedAlphaByte(
                quadWithColour(0x803F76E4, EnumFacing.UP)));
        assertEquals(0x00, ForgeBlockFaceData.bakedAlphaByte(
                quadWithColour(0x003F76E4, EnumFacing.UP)));
    }

    @Test
    void quadWithoutColourElementIsOpaque() {
        assertEquals(255, ForgeBlockFaceData.bakedAlphaByte(quadWithoutColour(EnumFacing.UP)));
    }

    @Test
    void meshBuffersCarryAlphaIntoTheGeneralRecord() {
        MeshBuffers buffers = new MeshBuffers();
        int layer = TerrainLayer.TRANSLUCENT.ordinal();
        buffers.addGeneralQuad(layer, new float[12], 5, 0, 0, 0,
                GeneralQuad.FULL_SPRITE_UV_PACKED, 200, 0x80, 0, 0, 0.5f, 0.5f);
        GeneralQuad quad = buffers.generalQuad(layer, 0);
        assertEquals(200, quad.shade());
        assertEquals(0x80, quad.alpha());
        // The plain form (fluids, crack overlay - geometry vanilla itself draws with
        // alpha 1.0) stays opaque.
        buffers.addGeneralQuad(layer, new float[12], 5, 0, 0, 0,
                GeneralQuad.FULL_SPRITE_UV_PACKED, 200, 0, 0, 0.5f, 0.5f);
        assertEquals(GeneralQuad.NO_ALPHA, buffers.generalQuad(layer, 1).alpha());
        assertThrows(IllegalArgumentException.class, () -> buffers.addGeneralQuad(
                layer, new float[12], 5, 0, 0, 0, GeneralQuad.FULL_SPRITE_UV_PACKED,
                200, 256, 0, 0, 0.5f, 0.5f));
    }
}
