package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.security.CodeSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Legacy-zero slice 6: {@code HostSlabSpace} was the last §1-4 inventory class still sitting in
 * production sources with zero production consumers (production drives the terrain store
 * through {@code VulkanSlabSpace} only). It now lives in :facet-vulkan's test-fixtures
 * sources, and this module's tests consume its jar through the testFixturesEmbed
 * configuration (adopted when this module compiled at release 21 and its request could
 * not resolve the fixtures' standard Gradle variant, which carries :facet-vulkan's JVM 25
 * attribute; the module compiles at release 25 now, and the named configuration remains
 * the delivery shape).
 *
 * <p>The pins are stated as code-source facts, because that is what "not in production" means
 * observably from here: the fixture class may resolve on a test classpath, but only out of the
 * test-fixtures artifact, while the production slab family must resolve out of anything but
 * that artifact. A source copy of the fixture in this module was not an alternative in the
 * release-21 period either - the FFM surface the fixture names was still preview there
 * (branch CI run 46504511330 measured exactly that compile failure).
 */
class HostSlabSpaceRemovalContractTest {

    private static final String FIXTURE = "org.soutalab.facet.vulkan.terrain.lane1.HostSlabSpace";

    private static final String[] PRODUCTION = {
            "org.soutalab.facet.vulkan.terrain.lane1.SlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.VulkanSlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.TerrainSectionStore",
    };

    private static String codeSourceOf(Class<?> clazz) {
        CodeSource source = clazz.getProtectionDomain().getCodeSource();
        assertNotNull(source, clazz.getName() + " has no code source to inspect");
        return source.getLocation().toString().toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean fromTestFixtures(Class<?> clazz) {
        String location = codeSourceOf(clazz);
        return location.contains("testfixture") || location.contains("test-fixtures");
    }

    @Test
    void fixtureArrivesOnlyThroughTheTestFixturesArtifact() throws Exception {
        Class<?> fixture = Class.forName(FIXTURE);
        assertTrue(fromTestFixtures(fixture),
                "HostSlabSpace must come from the test-fixtures artifact, not production: "
                        + codeSourceOf(fixture));
    }

    @Test
    void productionSlabFamilyDoesNotArriveThroughTestFixtures() throws Exception {
        for (String name : PRODUCTION) {
            Class<?> clazz = Class.forName(name);
            assertFalse(fromTestFixtures(clazz),
                    name + " is production and must not resolve out of test fixtures: "
                            + codeSourceOf(clazz));
        }
    }

    @Test
    void fixtureAndProductionSetsAreDisjoint() {
        for (String name : PRODUCTION) {
            assertTrue(!name.equals(FIXTURE), name + " is in both sets");
        }
    }
}
