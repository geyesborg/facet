package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Slice 2 of the legacy-zero refactor (REFACTOR-LEGACY-ZERO-2026-12-01 section 1-3):
 * the four test-only lane2 islands are gone. The pre-removal census counted every
 * reference in the tree and found each of them referenced only from tests, never
 * from production code, resources or string/reflection lookups, and none of them
 * referenced another. This test pins the removal so the dead group cannot quietly
 * come back, and pins the surviving lane2 residents so the cut cannot widen.
 */
class Lane2IslandRemovalContractTest {

    private static final String[] REMOVED = {
            "org.soutalab.facet.vulkan.lane2.NonTerrainCuller",
            "org.soutalab.facet.vulkan.lane2.Lane2FixedPipelines",
            "org.soutalab.facet.vulkan.lane2.ModelRunMerger",
            "org.soutalab.facet.vulkan.lane2.ParticleInstancer"
    };

    private static final String[] SURVIVORS = {
            "org.soutalab.facet.vulkan.lane2.Lane2ImmediateState",
            "org.soutalab.facet.vulkan.lane2.Lane2StateMirror",
            "org.soutalab.facet.vulkan.lane2.BufferBuilderIntegrityProbe"
    };

    @Test
    void removedIslandsDoNotResolve() {
        for (String name : REMOVED) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName(name),
                    name + " was removed as a test-only island and must not return");
        }
    }

    @Test
    void removedIslandsNestedTypesDoNotResolve() {
        // The islands' nested vocabulary (Candidate/Result/Kind and friends) was
        // consumed by the shared contract tests; it goes with the outer classes.
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("org.soutalab.facet.vulkan.lane2.NonTerrainCuller$Candidate"));
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("org.soutalab.facet.vulkan.lane2.NonTerrainCuller$Result"));
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("org.soutalab.facet.vulkan.lane2.NonTerrainCuller$Kind"));
    }

    @Test
    void productionResidentsStillResolve() {
        for (String name : SURVIVORS) {
            assertDoesNotThrow(() -> Class.forName(name),
                    name + " has production references and must stay");
        }
    }
}
