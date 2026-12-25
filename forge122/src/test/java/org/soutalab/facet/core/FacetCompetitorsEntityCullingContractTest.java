package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The EntityCulling refusals (issue #429 section 1, ledger R-173).
 *
 * <p>The policy was decided on 2026-11-30 - the EntityCulling mods are not coexisted with,
 * because Facet's own per-entity / block-entity occlusion culling is the superset - but the
 * refusal itself was a debt until Facet's implementation landed (PR #469: the per-AABB Hi-Z
 * test in {@code OcclusionCullManager}). This test pins the enabled form: both builds are in
 * the known-competitor table with the markers verified in their shipped 1.12.2 jars, and each
 * marker on its own produces a refusal that names its build. The two jars both carry the
 * modid {@code entityculling}, so the entries must stay distinguishable by marker and by the
 * name the refusal prints; if one entry fell out, that build would load alongside Facet and
 * the two cullers would double-cull the same subjects with independent verdicts.
 */
class FacetCompetitorsEntityCullingContractTest {

    /** {marker class resource, the name the refusal message must carry} for the two builds. */
    private static final String[][] ENTITY_CULLING_ENTRIES = {
            {"dev/tr7zw/entityculling/EntityCullingMod.class", "EntityCulling (entityculling, tr7zw)"},
            {"meldexun/entityculling/EntityCulling.class", "Entity Culling (entityculling, meldexun)"},
    };

    @Test
    void bothBuildsAreInTheTableWithMarkersAndReasons() throws Exception {
        List<List<String>> known = knownTable();
        for (String[] expected : ENTITY_CULLING_ENTRIES) {
            List<String> entry = entryWithMarker(known, expected[0]);
            assertNotNull(entry, "the table carries the marker " + expected[0]);
            assertEquals(expected[1], entry.get(1), "the entry names its build");
            assertTrue(entry.get(2).contains("occlusion culling"),
                    "the reason names the occlusion culling the build performs");
            assertTrue(entry.get(2).contains("Hi-Z"),
                    "the reason names Facet's own Hi-Z implementation as the superset");
        }
    }

    @Test
    void eachBuildsMarkerAloneProducesANamedRefusal() {
        for (String[] expected : ENTITY_CULLING_ENTRIES) {
            IllegalStateException refusal = assertThrows(IllegalStateException.class,
                    () -> FacetCompetitors.check(loaderReporting(Set.of(expected[0]))),
                    "a classpath carrying " + expected[0] + " is refused");
            assertTrue(refusal.getMessage().contains("- " + expected[1]),
                    "the refusal names " + expected[1]);
        }
    }

    @Test
    void bothMarkersTogetherProduceOneRefusalNamingBothBuilds() {
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> FacetCompetitors.check(loaderReporting(
                        Set.of(ENTITY_CULLING_ENTRIES[0][0], ENTITY_CULLING_ENTRIES[1][0]))),
                "a classpath carrying both builds is refused");
        for (String[] expected : ENTITY_CULLING_ENTRIES) {
            assertTrue(refusal.getMessage().contains("- " + expected[1]),
                    "the refusal names " + expected[1]);
        }
    }

    private static ClassLoader loaderReporting(Set<String> resources) {
        return new ClassLoader(null) {
            @Override
            public URL getResource(String name) {
                return resources.contains(name) ? markerUrl(name) : null;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static List<List<String>> knownTable() throws Exception {
        Field field = FacetCompetitors.class.getDeclaredField("KNOWN");
        field.setAccessible(true);
        return (List<List<String>>) field.get(null);
    }

    private static List<String> entryWithMarker(List<List<String>> known, String marker) {
        for (List<String> entry : known) {
            if (entry.get(0).equals(marker)) {
                return entry;
            }
        }
        return null;
    }

    private static URL markerUrl(String resource) {
        try {
            return URI.create("file:/instance/mods/competitor.jar/" + resource).toURL();
        } catch (MalformedURLException e) {
            throw new AssertionError(e);
        }
    }
}
