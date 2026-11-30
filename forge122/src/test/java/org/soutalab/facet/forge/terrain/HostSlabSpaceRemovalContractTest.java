package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Legacy-zero slice 6: {@code HostSlabSpace} was the last §1-4 inventory class still sitting in
 * production sources with zero production consumers (production drives the terrain store
 * through {@code VulkanSlabSpace} only). It now lives in facet-vulkan's test sources as that
 * module's fixture, and forge122 tests hold their own copy ({@link TestSlabSpace}).
 *
 * <p>The non-resolution assertion is made from this module on purpose: forge122's test
 * classpath reaches facet-vulkan's production (main) classes only, never its test classes, so
 * a {@link ClassNotFoundException} here proves the production jar no longer carries the class -
 * the one place the absence cannot be observed from facet-vulkan's own tests.
 */
class HostSlabSpaceRemovalContractTest {

    private static final String REMOVED = "org.soutalab.facet.vulkan.terrain.lane1.HostSlabSpace";

    private static final String[] SURVIVING = {
            "org.soutalab.facet.vulkan.terrain.lane1.SlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.VulkanSlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.TerrainSectionStore",
    };

    @Test
    void productionJarCarriesNoHostSlabSpace() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName(REMOVED),
                "HostSlabSpace must not resolve from the production classpath");
    }

    @Test
    void productionSlabFamilyStillResolves() throws Exception {
        for (String name : SURVIVING) {
            Class.forName(name);
        }
    }

    @Test
    void removedAndSurvivingSetsAreDisjoint() {
        for (String name : SURVIVING) {
            assertTrue(!name.equals(REMOVED), name + " is in both sets");
        }
    }

    @Test
    void localFixtureBehavesAsASlabSpace() {
        SlabSpace space = new TestSlabSpace(1 << 16);
        assertEquals(1 << 16, space.capacity());
        assertEquals(64, space.segment(128, 64).byteSize());
        assertEquals(0L, space.bufferHandle());
        assertEquals(0L, space.bufferBaseOffset());
        assertThrows(IndexOutOfBoundsException.class, () -> space.segment(1 << 16, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> space.segment(-1, 0));
    }
}
