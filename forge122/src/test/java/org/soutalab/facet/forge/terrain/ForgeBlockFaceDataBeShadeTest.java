package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The block-entity shade pins (q-facet-v040-0237): a harvested quad's shade byte
 * is the GL standard-lighting diffuse factor of its normal - the lighting
 * {@code TileEntityRendererDispatcher} draws the same {@code ModelBase} model
 * under ({@code RenderHelper.enableStandardItemLighting}: light-model ambient
 * 0.4 plus two directional lights of diffuse 0.6 in the directions
 * normalize(0.2, 1, -0.7) and normalize(-0.2, 1, 0.7), vertex colour white) -
 * not the flat 255 the conversion used to write for every facing.
 */
class ForgeBlockFaceDataBeShadeTest {

    private static int shade(float x, float y, float z) {
        return ForgeBlockFaceData.beGlShadeByte(GeneralQuad.packNormal(x, y, z));
    }

    @Test
    void axisFacingsMatchTheGlStandardLightingTable() {
        // Up saturates: 0.4 + 0.6 * (1 / sqrt(1.53)) * 2 = 1.37, clamped to 1.
        assertEquals(255, shade(0.0f, 1.0f, 0.0f));
        // Down receives the ambient floor only: 0.4 * 255 = 102.
        assertEquals(102, shade(0.0f, -1.0f, 0.0f));
        // North and south each face one light at 0.7 / sqrt(1.53):
        // 0.4 + 0.6 * 0.5658 = 0.7395 -> 189.
        assertEquals(189, shade(0.0f, 0.0f, -1.0f));
        assertEquals(189, shade(0.0f, 0.0f, 1.0f));
        // West and east each face one light at 0.2 / sqrt(1.53):
        // 0.4 + 0.6 * 0.1617 = 0.4970 -> 127.
        assertEquals(127, shade(1.0f, 0.0f, 0.0f));
        assertEquals(127, shade(-1.0f, 0.0f, 0.0f));
    }

    @Test
    void diagonalNormalsFollowTheSameTwoLightSum() {
        // A normal facing away from both lights keeps the ambient floor.
        assertEquals(102, shade(0.0f, -1.0f, -1.0f));
        // (0.3, -0.5, 0.8) is exactly perpendicular to light 1 (raw dot
        // -0.06 - 0.5 + 0.56 = 0) and back-facing to light 0, so it too sits
        // at the ambient floor - it is NOT an interior case.
        assertEquals(102, shade(0.3f, -0.5f, 0.8f));
        // A tilted normal lit by one light lands strictly inside the range
        // (no clamp at either end): (0.3, 0.5, 0.8) is perpendicular to
        // light 0 and faces light 1 at 1 / (sqrt(0.98) * sqrt(1.53)):
        // 0.4 + 0.6 * 0.8165 = 0.8899 -> 227.
        int tilted = shade(0.3f, 0.5f, 0.8f);
        assertEquals(227, tilted);
        assertTrue(tilted > 102 && tilted < 255, "tilted shade in (102, 255): " + tilted);
    }

    @Test
    void appendBeQuadRecordWritesTheGlShadeNotFullBrightness() {
        // The record conversion itself: the shade slot (meta word 3, low byte)
        // carries the GL factor of the quad's normal, alpha stays 255.
        FloatArrayList positions = new FloatArrayList();
        IntArrayList meta = new IntArrayList();
        IntArrayList uvs = new IntArrayList();
        ByteArrayList cullFaces = new ByteArrayList();
        ByteArrayList layerFaces = new ByteArrayList();
        StaticBeModelHarvest.Quad quad = new StaticBeModelHarvest.Quad(
                new float[]{0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, 1},
                new float[]{0, 0, 1, 0, 1, 1, 0, 1},
                GeneralQuad.packNormal(0.0f, -1.0f, 0.0f));
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/chest") {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, 0, 0, false);
        ForgeBlockFaceData.appendBeQuadRecord(positions, meta, uvs, cullFaces, layerFaces,
                new AtlasSpriteIndex(), quad, sprite);
        assertEquals(4, meta.size());
        assertEquals(102, meta.getInt(3) & 0xFF);
        assertEquals(255, (meta.getInt(3) >>> 8) & 0xFF);
    }
}
