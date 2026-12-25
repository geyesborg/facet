package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Each auxiliary column base in {@link SectionDesc} has exactly two shapes: its {@code -1}
 * absent sentinel ({@code NO_AUXILIARY} / {@code NO_MID_TEXCOORD} / {@code NO_MID_BLOCK}) or a
 * non-negative offset into the auxiliary slab. A value below {@code -1} desyncs the two reader
 * families: the terrain shaders treat any negative base as absent (fallback values, never a
 * read), while {@code hasAuxiliaryColumn()} / {@code hasMidTexCoordColumn()} /
 * {@code hasMidBlockColumn()} treat {@code != -1} as present, so the section store would hand
 * a negative offset to {@code releaseDeferred} for a column the GPU never read. The compact
 * constructor refuses that third shape beside the slab-offset and quad-count guards it
 * already carries; {@code readFrom} goes through the same constructor, so a corrupted
 * descriptor image cannot resurrect it either.
 */
class SectionDescAuxiliaryBaseContractTest {

    private static SectionDesc desc(int mcEntityBase, int midTexCoordBase, int midBlockBase) {
        return new SectionDesc(1, 2, 3, 0, 0L, 0L, 4, 2, 0,
                mcEntityBase, midTexCoordBase, midBlockBase);
    }

    @Test
    void absentSentinelsAndZeroBasesAreAccepted() {
        SectionDesc absent = desc(SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD,
                SectionDesc.NO_MID_BLOCK);
        assertFalse(absent.hasAuxiliaryColumn());
        assertFalse(absent.hasMidTexCoordColumn());
        assertFalse(absent.hasMidBlockColumn());
        // Offset zero is a real column at the slab base, not an absent one.
        SectionDesc atBase = desc(0, 0, 0);
        assertTrue(atBase.hasAuxiliaryColumn());
        assertTrue(atBase.hasMidTexCoordColumn());
        assertTrue(atBase.hasMidBlockColumn());
        SectionDesc armed = desc(2048, 512, 1024);
        assertTrue(armed.hasAuxiliaryColumn());
        assertTrue(armed.hasMidTexCoordColumn());
        assertTrue(armed.hasMidBlockColumn());
    }

    @Test
    void mcEntityBaseBelowTheSentinelIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> desc(-2, SectionDesc.NO_MID_TEXCOORD, SectionDesc.NO_MID_BLOCK));
        assertThrows(IllegalArgumentException.class,
                () -> desc(Integer.MIN_VALUE, SectionDesc.NO_MID_TEXCOORD,
                        SectionDesc.NO_MID_BLOCK));
    }

    @Test
    void midTexCoordBaseBelowTheSentinelIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> desc(SectionDesc.NO_AUXILIARY, -2, SectionDesc.NO_MID_BLOCK));
        assertThrows(IllegalArgumentException.class,
                () -> desc(SectionDesc.NO_AUXILIARY, Integer.MIN_VALUE,
                        SectionDesc.NO_MID_BLOCK));
    }

    @Test
    void midBlockBaseBelowTheSentinelIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> desc(SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD, -2));
        assertThrows(IllegalArgumentException.class,
                () -> desc(SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD,
                        Integer.MIN_VALUE));
    }
}
