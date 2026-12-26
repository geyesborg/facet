package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Resource packs paint one picture across the 3x2 Custom Sky tiles, so the sides must stand upright and
 * tiles that touch in the picture must touch on the box. A side turned the wrong way shows as a hard
 * vertical edge in the sky with clouds running up and down. The box's real vertices are read back here.
 */
class FacetCustomSkyBoxLayoutContractTest {

    private static final int TOP_LEFT = 0;
    private static final int BOTTOM_LEFT = 1;
    private static final int BOTTOM_RIGHT = 2;
    private static final int TOP_RIGHT = 3;

    /** Box positions by tile (reading order) and corner of the tile, found by texture coordinate. */
    private static List<Float>[][] box() {
        BufferBuilder buffer = new BufferBuilder(4096);
        buffer.begin(7, DefaultVertexFormats.POSITION_TEX);
        FacetCustomSky.emitSkybox(buffer);
        buffer.finishDrawing();
        assertEquals(24, buffer.getVertexCount(), "six sides of four corners");
        ByteBuffer bytes = buffer.getByteBuffer();
        int stride = DefaultVertexFormats.POSITION_TEX.getSize();
        @SuppressWarnings("unchecked")
        List<Float>[][] tiles = new List[6][4];
        for (int quad = 0; quad < 6; quad++) {
            float minU = Float.MAX_VALUE;
            float minV = Float.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                int at = (quad * 4 + i) * stride;
                minU = Math.min(minU, bytes.getFloat(at + 12));
                minV = Math.min(minV, bytes.getFloat(at + 16));
            }
            int tile = Math.round(minV * 2.0F) * 3 + Math.round(minU * 3.0F);
            for (int i = 0; i < 4; i++) {
                int at = (quad * 4 + i) * stride;
                boolean right = bytes.getFloat(at + 12) > minU + 0.1F;
                boolean bottom = bytes.getFloat(at + 16) > minV + 0.1F;
                int corner = right ? (bottom ? BOTTOM_RIGHT : TOP_RIGHT) : (bottom ? BOTTOM_LEFT : TOP_LEFT);
                tiles[tile][corner] =
                        List.of(bytes.getFloat(at), bytes.getFloat(at + 4), bytes.getFloat(at + 8));
            }
        }
        return tiles;
    }

    @Test
    void everySideStandsUpright() {
        List<Float>[][] box = box();
        for (int tile = 2; tile < 6; tile++) {
            assertEquals(100.0F, box[tile][TOP_LEFT].get(1), "tile " + tile + " top left");
            assertEquals(100.0F, box[tile][TOP_RIGHT].get(1), "tile " + tile + " top right");
            assertEquals(-100.0F, box[tile][BOTTOM_LEFT].get(1), "tile " + tile + " bottom left");
            assertEquals(-100.0F, box[tile][BOTTOM_RIGHT].get(1), "tile " + tile + " bottom right");
        }
        for (List<Float> corner : box[0]) {
            assertEquals(-100.0F, corner.get(1), "tile 0 is the bottom");
        }
        for (List<Float> corner : box[1]) {
            assertEquals(100.0F, corner.get(1), "tile 1 is the top");
        }
    }

    @Test
    void theSidesJoinAroundTheBoxInThePicturesOrder() {
        List<Float>[][] box = box();
        int[] around = {3, 4, 5, 2};
        for (int i = 0; i < 4; i++) {
            int left = around[i];
            int right = around[(i + 1) % 4];
            assertEquals(box[left][TOP_RIGHT], box[right][TOP_LEFT], left + " joins " + right + " at the top");
            assertEquals(box[left][BOTTOM_RIGHT], box[right][BOTTOM_LEFT],
                    left + " joins " + right + " at the bottom");
        }
    }

    @Test
    void theTopAndBottomJoinTheMiddleSide() {
        List<Float>[][] box = box();
        assertEquals(box[1][BOTTOM_LEFT], box[4][TOP_LEFT]);
        assertEquals(box[1][BOTTOM_RIGHT], box[4][TOP_RIGHT]);
        assertEquals(box[0][TOP_LEFT], box[4][BOTTOM_LEFT]);
        assertEquals(box[0][TOP_RIGHT], box[4][BOTTOM_RIGHT]);
    }

    @Test
    void theBoxFacesTheSameWayAsMcpatchers() {
        List<Float>[][] box = box();
        for (List<Float> corner : box[4]) {
            assertEquals(-100.0F, corner.get(0), "MCPatcher puts the middle side at -X");
        }
        Set<List<Float>> corners = new HashSet<>();
        for (List<Float>[] tile : box) {
            corners.addAll(List.of(tile));
        }
        assertTrue(corners.size() == 8, "the six sides must share the box's eight corners");
    }
}
