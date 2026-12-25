package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Registration contract for {@link LodPalette}: an entry's spanFlags must fit the 9-bit
 * flag field of a {@link ColumnarSpan} and its materialClass the 8-bit class field of a
 * {@link LodQuad} (wider values were masked downstream and aliased another material),
 * and a full palette excludes new materials instead of aliasing material 1. The disk
 * reader refuses a snapshot it cannot represent so the caller regenerates the chunk.
 */
class LodPaletteRegistrationContractTest {

    @Test
    void refusesSpanFlagsOutsideTheNineBitSpanField() {
        LodPalette palette = new LodPalette();
        int stone = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        assertThrows(IllegalArgumentException.class, () -> palette.registerSynthetic(
                0x111111, LodQuad.MAX_ALPHA_6, 512, LodQuad.MATERIAL_SOLID, false));
        assertThrows(IllegalArgumentException.class, () -> palette.registerSynthetic(
                0x111111, LodQuad.MAX_ALPHA_6, -1, LodQuad.MATERIAL_SOLID, false));
        assertThrows(IllegalArgumentException.class, () -> palette.findOrRegisterSynthetic(
                0x222222, LodQuad.MAX_ALPHA_6, 512 | ColumnarSpan.FLAG_WATER,
                LodQuad.MATERIAL_WATER, false));
        assertEquals(stone + 1, palette.size(), "refused entries must not be registered");

        int widest = palette.registerSynthetic(0x333333, LodQuad.MAX_ALPHA_6, 0x1FF,
                LodQuad.MATERIAL_SOLID, false);
        assertEquals(0x1FF, palette.entry(widest).spanFlags());
    }

    @Test
    void refusesMaterialClassOutsideTheEightBitQuadField() {
        LodPalette palette = new LodPalette();
        palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        assertThrows(IllegalArgumentException.class, () -> palette.registerSynthetic(
                0x111111, LodQuad.MAX_ALPHA_6, 0, 256, false));
        assertThrows(IllegalArgumentException.class, () -> palette.registerSynthetic(
                0x111111, LodQuad.MAX_ALPHA_6, 0, -1, false));
        assertEquals(2, palette.size(), "refused entries must not be registered");

        int widest = palette.registerSynthetic(0x333333, LodQuad.MAX_ALPHA_6, 0, 0xFF, false);
        assertEquals(0xFF, palette.entry(widest).materialClass());
    }

    @Test
    void fullPaletteExcludesNewMaterialsInsteadOfAliasingMaterialOne() {
        LodPalette palette = fillToCap();
        assertEquals(LodPalette.MAX_MATERIALS, palette.size());
        assertEquals(0, palette.entry(1).rgb24());

        assertEquals(LodPalette.AIR_ID, palette.registerSynthetic(
                0xABCDEF, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SOLID, false));
        assertEquals(LodPalette.AIR_ID, palette.findOrRegisterSynthetic(
                0xABCDEF, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SOLID, false));
        assertEquals(LodPalette.MAX_MATERIALS, palette.size());
        assertEquals(0, palette.entry(1).rgb24(), "material 1 must keep its own entry");

        // A tuple already registered still resolves at the cap.
        assertEquals(1, palette.findOrRegisterSynthetic(
                0, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SOLID, false));
    }

    @Test
    void decodeRefusesSnapshotEntryOutsideThePackedFields() {
        LodPalette flagsTarget = new LodPalette();
        assertNull(LodDiskStore.decodeGrid(snapshotPayload(512, LodQuad.MATERIAL_SOLID), flagsTarget));
        assertEquals(1, flagsTarget.size(), "refused snapshot entry must not be registered");

        LodPalette classTarget = new LodPalette();
        assertNull(LodDiskStore.decodeGrid(snapshotPayload(0, 256), classTarget));
        assertEquals(1, classTarget.size(), "refused snapshot entry must not be registered");
    }

    @Test
    void decodeRefusesWhenTargetPaletteIsFull() {
        LodPalette target = fillToCap();
        assertNull(LodDiskStore.decodeGrid(
                snapshotPayload(0, LodQuad.MATERIAL_SOLID), target),
                "a snapshot material the full palette cannot hold must refuse the chunk");
    }

    @Test
    void decodeStillRemapsAValidSnapshotEntry() {
        LodPalette target = new LodPalette();
        int stone = target.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        ColumnarSpan.ColumnGrid grid = LodDiskStore.decodeGrid(
                snapshotPayload(ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT,
                        LodQuad.MATERIAL_WATER), target);
        assertNotNull(grid);
        int remapped = ColumnarSpan.materialId(grid.spans[0]);
        assertEquals(stone + 1, remapped);
        assertEquals(ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT,
                target.entry(remapped).spanFlags());
        assertEquals(LodQuad.MATERIAL_WATER, target.entry(remapped).materialClass());
    }

    @Test
    void inRangeRegistrationIsUnchanged() {
        LodPalette palette = new LodPalette();
        int first = palette.registerSynthetic(0x1_112233, 100, ColumnarSpan.FLAG_LEAF,
                LodQuad.MATERIAL_FOLIAGE, true);
        int second = palette.registerSynthetic(0x445566, -5, 0, LodQuad.MATERIAL_SOLID, false);
        assertEquals(1, first);
        assertEquals(2, second);
        assertEquals(0x112233, palette.entry(first).rgb24());
        assertEquals(LodQuad.MAX_ALPHA_6, palette.entry(first).alpha6());
        assertEquals(0, palette.entry(second).alpha6());
        assertEquals(2, palette.snapshotEntries().size());
        assertEquals(first, palette.findOrRegisterSynthetic(0x112233, LodQuad.MAX_ALPHA_6,
                ColumnarSpan.FLAG_LEAF, LodQuad.MATERIAL_FOLIAGE, true));
    }

    private static LodPalette fillToCap() {
        LodPalette palette = new LodPalette();
        for (int i = 0; i < LodPalette.MAX_MATERIALS - 1; i++) {
            assertEquals(i + 1, palette.registerSynthetic(
                    i, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SOLID, false));
        }
        return palette;
    }

    /** One-entry palette snapshot (persisted id 1, rgb 0xABCDEF) over a 1x1 grid with one span. */
    private static byte[] snapshotPayload(int spanFlags, int materialClass) {
        ByteBuffer buf = ByteBuffer.allocate(4 + 21 + 8 + 1 + 8).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(1); // snapshotCount
        buf.putInt(1); // persisted materialId
        buf.putInt(0xABCDEF);
        buf.putInt(LodQuad.MAX_ALPHA_6);
        buf.putInt(spanFlags);
        buf.putInt(materialClass);
        buf.put((byte) 0);
        buf.putInt(1); // width
        buf.putInt(1); // spanCount
        buf.put((byte) 1); // column 0 length
        buf.putLong(ColumnarSpan.pack(0, 0, 1, ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0));
        return buf.array();
    }
}
