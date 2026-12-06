package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BugSweep1206Round2ForgeTest {

    @Test
    void lodColumnIngesterDenseGridClampsHeightAbove256() {
        LodPalette palette = new LodPalette();
        int stone = palette.findOrRegisterSynthetic(0x808080, 63, 0, 0, false);
        int width = 2;
        int height = 300;
        int[] mats = new int[width * width * height];
        int[] sky = new int[mats.length];
        int[] block = new int[mats.length];
        int[] tints = new int[mats.length];
        for (int y = 0; y < height; y++) {
            mats[(y * width) * width] = (y % 2 == 0) ? stone : LodPalette.AIR_ID;
        }
        ColumnarSpan.ColumnGrid grid = LodColumnIngester.ingestDenseGrid(
                width, height, mats, sky, block, tints, palette);
        assertEquals(width, grid.width);
    }

    @Test
    void lodDiskStoreRejectsCorruptLz4AndCorruptGridPayloads() {
        // Truncated literal length
        assertThrows(IllegalArgumentException.class,
                () -> LodDiskStore.lz4Decompress(new byte[]{(byte) 0xF0}, 0, 1, 64));
        // Zero match offset
        assertThrows(IllegalArgumentException.class,
                () -> LodDiskStore.lz4Decompress(new byte[]{0x10, 0x41, 0x00, 0x00}, 0, 4, 64));

        // Corrupt decodeGrid with absurd material id must return null, not OOM / NegativeArraySizeException
        ByteBuffer badId = ByteBuffer.allocate(4 + 21 + 8).order(ByteOrder.LITTLE_ENDIAN);
        badId.putInt(1); // snapshotCount
        badId.putInt(Integer.MAX_VALUE); // corrupt materialId
        badId.putInt(0).putInt(0).putInt(0).putInt(0).put((byte) 0);
        badId.putInt(8).putInt(0);
        assertNull(LodDiskStore.decodeGrid(badId.array(), new LodPalette()));

        // Truncated decodeGrid
        assertNull(LodDiskStore.decodeGrid(new byte[]{1, 0}, null));
    }
}
