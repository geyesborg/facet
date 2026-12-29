package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the derived aux-slab sizing seat (#4037 slice 1). Every expected value is an
 * independent literal worked out from the proposal's formula, not read back from the code
 * under test.
 */
class AuxSlabSizingContractTest {

    private static final long MIB = 1024L * 1024L;

    @Test
    void activeColumnBytesAreExactPerRequirement() {
        // Corner light alone: 8. The old fixed budget's 18 is light + mc_Entity + mid-texcoord;
        // a mid-block pack is 34 — the accounting gap this proposal exists to close.
        assertEquals(8L, AuxSlabSizing.activeColumnBytes(TerrainVertexRequirements.NONE));
        assertEquals(18L, AuxSlabSizing.activeColumnBytes(
                new TerrainVertexRequirements(true, false, false, true, false)));
        assertEquals(34L, AuxSlabSizing.activeColumnBytes(
                new TerrainVertexRequirements(true, false, false, true, true)));
        assertEquals(24L, AuxSlabSizing.activeColumnBytes(
                new TerrainVertexRequirements(false, false, false, false, true)));
        assertThrows(IllegalArgumentException.class,
                () -> AuxSlabSizing.activeColumnBytes(null));
    }

    @Test
    void derivedSizeIsSectionsTimesMeasuredQuadsTimesColumnBytes() {
        // 1,381 resident sections (the measured in-cone count) x 4,000 quads x 34 B/quad.
        AuxSlabSizing.Size size = AuxSlabSizing.derivedBytes(
                1381L, 4096L, 4000L, 34L, 16L * MIB, 1024L * MIB);
        assertEquals(187_816_000L, size.bytes());
        assertFalse(size.floored());
        assertFalse(size.capped());

        // The same residency at the old 18 B/quad assumption is the undersized budget.
        AuxSlabSizing.Size oldAssumption = AuxSlabSizing.derivedBytes(
                1381L, 4096L, 4000L, 18L, 16L * MIB, 1024L * MIB);
        assertEquals(99_432_000L, oldAssumption.bytes());
    }

    @Test
    void residentSectionsClampAtTheCeiling() {
        // Render distance beyond the resident ceiling buys no more slab.
        AuxSlabSizing.Size size = AuxSlabSizing.derivedBytes(
                100_000L, 4096L, 1000L, 18L, 0L, Long.MAX_VALUE);
        assertEquals(73_728_000L, size.bytes());
        assertFalse(size.capped());
    }

    @Test
    void floorAppliesToSmallSetupsAndZeroInputs() {
        AuxSlabSizing.Size small = AuxSlabSizing.derivedBytes(
                10L, 4096L, 100L, 18L, 16L * MIB, 1024L * MIB);
        assertEquals(16L * MIB, small.bytes());
        assertTrue(small.floored());
        assertFalse(small.capped());

        AuxSlabSizing.Size zero = AuxSlabSizing.derivedBytes(
                0L, 4096L, 0L, 34L, 16L * MIB, 1024L * MIB);
        assertEquals(16L * MIB, zero.bytes());
        assertTrue(zero.floored());
    }

    @Test
    void capIsAHardCeilingAndReportsItself() {
        AuxSlabSizing.Size size = AuxSlabSizing.derivedBytes(
                4096L, 4096L, 8000L, 34L, 16L * MIB, 256L * MIB);
        assertEquals(256L * MIB, size.bytes());
        assertTrue(size.capped());
        assertFalse(size.floored());

        // Cap wins over floor: a floor above the GPU-budget cap must not break the cap.
        AuxSlabSizing.Size floorAboveCap = AuxSlabSizing.derivedBytes(
                0L, 4096L, 0L, 34L, 512L * MIB, 256L * MIB);
        assertEquals(256L * MIB, floorAboveCap.bytes());
        assertTrue(floorAboveCap.floored());
        assertTrue(floorAboveCap.capped());
    }

    @Test
    void overflowSaturatesToTheCapInsteadOfWrapping() {
        AuxSlabSizing.Size size = AuxSlabSizing.derivedBytes(
                Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 34L, 0L, 256L * MIB);
        assertEquals(256L * MIB, size.bytes());
        assertTrue(size.capped());
    }

    @Test
    void negativeInputsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                -1L, 4096L, 1000L, 18L, 0L, MIB));
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                10L, -1L, 1000L, 18L, 0L, MIB));
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                10L, 4096L, -1L, 18L, 0L, MIB));
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                10L, 4096L, 1000L, -18L, 0L, MIB));
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                10L, 4096L, 1000L, 18L, -1L, MIB));
        assertThrows(IllegalArgumentException.class, () -> AuxSlabSizing.derivedBytes(
                10L, 4096L, 1000L, 18L, 0L, -1L));
    }

    @Test
    void hysteresisIgnoresSmallMovementAndResizesOnRealChange() {
        long current = 160L * MIB;
        // Within a 100 permille (10%) band either way: no realloc.
        assertFalse(AuxSlabSizing.shouldResize(current, current, 100));
        assertFalse(AuxSlabSizing.shouldResize(current, 170L * MIB, 100));
        assertFalse(AuxSlabSizing.shouldResize(current, 150L * MIB, 100));
        // Exactly at the band edge is not beyond it.
        assertFalse(AuxSlabSizing.shouldResize(1000L, 1100L, 100));
        // Beyond the band: grow and shrink both resize.
        assertTrue(AuxSlabSizing.shouldResize(current, 256L * MIB, 100));
        assertTrue(AuxSlabSizing.shouldResize(current, 100L * MIB, 100));
        assertTrue(AuxSlabSizing.shouldResize(1000L, 1101L, 100));
        // Zero band (pack / render-distance switch): any difference resizes.
        assertTrue(AuxSlabSizing.shouldResize(current, current + 1L, 0));
        assertFalse(AuxSlabSizing.shouldResize(current, current, 0));
        // From nothing, any derived size resizes; to nothing from nothing does not.
        assertTrue(AuxSlabSizing.shouldResize(0L, 16L * MIB, 100));
        assertFalse(AuxSlabSizing.shouldResize(0L, 0L, 100));
    }

    @Test
    void hysteresisRefusesNegativeInputsAndSurvivesHugeSizes() {
        assertThrows(IllegalArgumentException.class,
                () -> AuxSlabSizing.shouldResize(-1L, MIB, 100));
        assertThrows(IllegalArgumentException.class,
                () -> AuxSlabSizing.shouldResize(MIB, -1L, 100));
        assertThrows(IllegalArgumentException.class,
                () -> AuxSlabSizing.shouldResize(MIB, MIB, -1));
        // Saturating cross-multiplication: no overflow into a wrong verdict.
        assertTrue(AuxSlabSizing.shouldResize(Long.MAX_VALUE / 2L, Long.MAX_VALUE, 100));
        assertFalse(AuxSlabSizing.shouldResize(Long.MAX_VALUE, Long.MAX_VALUE, 100));
    }
}
