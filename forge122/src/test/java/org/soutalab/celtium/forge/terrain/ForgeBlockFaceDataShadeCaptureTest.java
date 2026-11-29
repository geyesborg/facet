package org.soutalab.celtium.forge.terrain;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The shade-capture pins of GRASS-SHADE-ORIGIN-CHECK-2026-11-29 section 6-4: the pool
 * takes a general quad's directional shade from the vertex colour FaceBakery baked -
 * never from the geometric normal, whose dominant-axis derivation gave every cross
 * quad the west/east 0.6 (their {@code shade: false} elements bake white, factor 1.0).
 * The fallback table is {@link TerrainDirs#SHADE}, the same table the axis path bakes
 * into every PackedAxisQuad - the pin that used to live in the shader's transcription
 * test lives here now, beside the table itself.
 */
class ForgeBlockFaceDataShadeCaptureTest {

    private static TextureAtlasSprite sprite() {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/tallgrass") {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, 0, 0, false);
        return sprite;
    }

    /**
     * One quad in FaceBakery's ITEM-format layout (7 ints per corner: position, colour,
     * UV, normal+padding) with the same baked colour on every corner, as FaceBakery
     * writes it. The positions are a cross element's diagonal plane; the normal int
     * carries the matching 45-degree normal (bytes 90, 0, 90 of 127).
     */
    private static BakedQuad quadWithColour(int colour, EnumFacing face) {
        float[][] corners = {{0, 0, 0}, {0, 1, 1}, {1, 1, 1}, {1, 0, 0}};
        int[] data = new int[28];
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(corners[c][0]);
            data[base + 1] = Float.floatToRawIntBits(corners[c][1]);
            data[base + 2] = Float.floatToRawIntBits(corners[c][2]);
            data[base + 3] = colour;
            data[base + 6] = 90 | (90 << 16);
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
    void shadeFalseCrossQuadCapturesWhite() {
        // (i) A cross quad: shade:false in the model, so FaceBakery baked -1 (white)
        // on both diagonal elements. The captured shade is 255 - factor 1.0 - where
        // the pre-fix shader derived 153 (0.6) from the 45-degree normal.
        assertEquals(255, ForgeBlockFaceData.bakedShadeByte(
                quadWithColour(-1, EnumFacing.NORTH)));
        assertEquals(255, ForgeBlockFaceData.bakedShadeByte(
                quadWithColour(-1, EnumFacing.WEST)));
    }

    @Test
    void shadedNorthFaceCapturesItsGrey() {
        // (ii) A shade:true north face: FaceBakery baked the 0.8 grey (204).
        assertEquals(204, ForgeBlockFaceData.bakedShadeByte(
                quadWithColour(0xFFCCCCCC, EnumFacing.NORTH)));
    }

    @Test
    void shadedWestFaceCapturesItsGrey() {
        // (iii) A shade:true west face: FaceBakery baked the 0.6 grey (153) - the
        // value itself is legitimate here; only its application to cross quads was
        // the defect.
        assertEquals(153, ForgeBlockFaceData.bakedShadeByte(
                quadWithColour(0xFF999999, EnumFacing.WEST)));
    }

    @Test
    void colourlessFormatFallsBackToTheFaceTable() {
        // (iv) No COLOR element: the facing's table value, FaceBakery's own table.
        assertEquals(204, ForgeBlockFaceData.bakedShadeByte(
                quadWithoutColour(EnumFacing.NORTH)));
        assertEquals(128, ForgeBlockFaceData.bakedShadeByte(
                quadWithoutColour(EnumFacing.DOWN)));
        // No facing either (an unculled quad in a colourless format): no shade.
        assertEquals(255, ForgeBlockFaceData.bakedShadeByte(quadWithoutColour(null)));
    }

    @Test
    void faceShadeTableIsTheVanillaTable() {
        // DOWN 0.5, UP 1.0, NORTH/SOUTH 0.8, WEST/EAST 0.6, as bytes over 255.
        assertArrayEquals(new int[]{128, 255, 204, 204, 153, 153}, TerrainDirs.SHADE);
    }
}
