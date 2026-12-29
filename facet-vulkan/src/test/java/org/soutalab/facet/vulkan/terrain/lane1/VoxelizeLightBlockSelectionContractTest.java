package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the {@code voxelizeLightBlocks} selection seat (#3844
 * slice 1): emission above zero selects, everything else does not, and
 * the candidate census in {@link ShadowVertexCensus} records exactly
 * what was noted. Expected values are literals from the vanilla
 * emission table (torch 14, glowstone 15, lit redstone lamp 15, unlit
 * lamp 0), not derived from the code under test.
 */
class VoxelizeLightBlockSelectionContractTest {

    @BeforeEach
    void reset() {
        ShadowVertexCensus.resetForTest();
    }

    @Test
    void emittingStatesSelectAndDarkStatesDoNot() {
        assertTrue(VoxelizeLightBlockSelection.isCandidate(14)); // torch
        assertTrue(VoxelizeLightBlockSelection.isCandidate(15)); // glowstone, lit lamp
        assertTrue(VoxelizeLightBlockSelection.isCandidate(1)); // weakest emitter still counts
        assertFalse(VoxelizeLightBlockSelection.isCandidate(0)); // unlit lamp, air, stone
    }

    @Test
    void moddedEmissionOutsideTheVanillaRangeClamps() {
        assertEquals(0, VoxelizeLightBlockSelection.clampEmission(-3));
        assertEquals(0, VoxelizeLightBlockSelection.clampEmission(0));
        assertEquals(7, VoxelizeLightBlockSelection.clampEmission(7));
        assertEquals(15, VoxelizeLightBlockSelection.clampEmission(15));
        assertEquals(15, VoxelizeLightBlockSelection.clampEmission(42));
        assertFalse(VoxelizeLightBlockSelection.isCandidate(-3));
        assertTrue(VoxelizeLightBlockSelection.isCandidate(42));
    }

    @Test
    void countIsExactOnAFixtureSection() {
        // One fixture section's emissions: stone, torch, glowstone, unlit
        // lamp, lit lamp, air, a modded over-range emitter, a modded
        // negative reading. Four candidates: torch, glowstone, lit lamp,
        // over-range emitter.
        int[] section = {0, 14, 15, 0, 15, 0, 42, -3};
        assertEquals(4, VoxelizeLightBlockSelection.countCandidates(section, 0, section.length));
        // A sub-slice counts only its own cells, both ways round.
        assertEquals(2, VoxelizeLightBlockSelection.countCandidates(section, 1, 3));
        assertEquals(0, VoxelizeLightBlockSelection.countCandidates(section, 3, 1));
        assertEquals(0, VoxelizeLightBlockSelection.countCandidates(section, section.length, 0));
        assertEquals(0, VoxelizeLightBlockSelection.countCandidates(new int[0], 0, 0));
    }

    @Test
    void outOfRangeSliceRefusesWhole() {
        int[] section = {14, 0, 15};
        assertThrows(IllegalArgumentException.class,
                () -> VoxelizeLightBlockSelection.countCandidates(null, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> VoxelizeLightBlockSelection.countCandidates(section, -1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> VoxelizeLightBlockSelection.countCandidates(section, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> VoxelizeLightBlockSelection.countCandidates(section, 2, 2));
        assertThrows(IllegalArgumentException.class,
                () -> VoxelizeLightBlockSelection.countCandidates(section, 4, 0));
        // The exact-fit boundaries stay valid.
        assertEquals(2, VoxelizeLightBlockSelection.countCandidates(section, 0, 3));
        assertEquals(0, VoxelizeLightBlockSelection.countCandidates(section, 3, 0));
    }

    @Test
    void censusRecordsNotedSectionsAndRefusesNegativeCounts() {
        ShadowVertexCensus.resetForTest();
        assertEquals(0L, ShadowVertexCensus.voxelizeLightSections());
        assertEquals(0L, ShadowVertexCensus.voxelizeLightCandidates());

        ShadowVertexCensus.noteVoxelizeLightBlockSection(4);
        ShadowVertexCensus.noteVoxelizeLightBlockSection(0);
        ShadowVertexCensus.noteVoxelizeLightBlockSection(17);

        assertEquals(3L, ShadowVertexCensus.voxelizeLightSections());
        assertEquals(21L, ShadowVertexCensus.voxelizeLightCandidates());
        assertEquals(17L, ShadowVertexCensus.lastVoxelizeLightSectionCandidates());

        // A refused note moves no census state.
        assertThrows(IllegalArgumentException.class,
                () -> ShadowVertexCensus.noteVoxelizeLightBlockSection(-1));
        assertEquals(3L, ShadowVertexCensus.voxelizeLightSections());
        assertEquals(21L, ShadowVertexCensus.voxelizeLightCandidates());
        assertEquals(17L, ShadowVertexCensus.lastVoxelizeLightSectionCandidates());
    }

    @Test
    void shadowPassLineCarriesTheCandidateCensus() {
        ShadowVertexCensus.resetForTest();
        ShadowVertexCensus.noteVoxelizeLightBlockSection(4);
        ShadowVertexCensus.noteVoxelizeLightBlockSection(17);
        String line = ShadowVertexCensus.formatShadowPassLine(10L);
        assertTrue(line.contains("voxelizeLightSections=2"), line);
        assertTrue(line.contains("voxelizeLightCandidates=21"), line);
        assertTrue(line.contains("voxelizeLightLastSection=17"), line);
    }
}
