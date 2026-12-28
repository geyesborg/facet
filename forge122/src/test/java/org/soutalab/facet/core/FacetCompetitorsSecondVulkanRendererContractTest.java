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
 * The second-Vulkan-renderer refusals (issue #6196, Souta's verdict).
 *
 * <p>VulkanMod-Next and Vulcanizator each draw through their own Vulkan
 * pipeline/presentation. Two Vulkan renderers cannot share one frame, so
 * they get the EntityCulling treatment: refused at startup naming the
 * conflict, instead of a silent coexistence that corrupts rendering. This
 * test pins both entries with the markers verified in their shipped 1.12.2
 * jars (vulkanmodnext-1.12.2-0.11.0.jar, modid {@code vulkanmodnext};
 * Vulcanizator-1.12.2-0.22.0-alpha22.jar, modid {@code vulkanmod_legacy}),
 * each marker alone producing a refusal that names its mod, and an instance
 * carrying neither not being refused. If an entry fell out, that renderer
 * would load alongside Facet with no verdict at all - the #6196 gap.
 */
class FacetCompetitorsSecondVulkanRendererContractTest {

    /** {marker class resource, the name the refusal message must carry}. */
    private static final String[][] SECOND_RENDERER_ENTRIES = {
            {"net/vulkanmodnext/VulkanModNext.class", "VulkanMod-Next (vulkanmodnext)"},
            {"net/vulkanmod/legacy/VulkanModLegacy.class", "Vulcanizator (vulkanmod_legacy)"},
    };

    @Test
    void bothSecondRenderersAreInTheTableWithMarkersAndReasons() throws Exception {
        List<List<String>> known = knownTable();
        for (String[] expected : SECOND_RENDERER_ENTRIES) {
            List<String> entry = entryWithMarker(known, expected[0]);
            assertNotNull(entry, "the table carries the marker " + expected[0]);
            assertEquals(expected[1], entry.get(1), "the entry names its mod");
            assertTrue(entry.get(2).contains("two Vulkan renderers"),
                    "the reason names the two-renderer conflict");
            assertTrue(entry.get(2).contains("remove"),
                    "the reason tells the user what to remove");
        }
    }

    @Test
    void eachMarkersClasspathAloneProducesANamedRefusal() {
        for (String[] expected : SECOND_RENDERER_ENTRIES) {
            IllegalStateException refusal = assertThrows(IllegalStateException.class,
                    () -> FacetCompetitors.check(loaderReporting(Set.of(expected[0]))),
                    "a classpath carrying " + expected[0] + " is refused");
            assertTrue(refusal.getMessage().contains("- " + expected[1]),
                    "the refusal names " + expected[1]);
        }
    }

    @Test
    void bothMarkersTogetherProduceOneRefusalNamingBothMods() {
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> FacetCompetitors.check(loaderReporting(
                        Set.of(SECOND_RENDERER_ENTRIES[0][0], SECOND_RENDERER_ENTRIES[1][0]))),
                "a classpath carrying both second renderers is refused");
        for (String[] expected : SECOND_RENDERER_ENTRIES) {
            assertTrue(refusal.getMessage().contains("- " + expected[1]),
                    "the refusal names " + expected[1]);
        }
    }

    @Test
    void anInstanceWithoutThemIsNotRefused() {
        assertDoesNotThrow(() -> FacetCompetitors.check(loaderReporting(Set.of())),
                "no marker resources on the classpath means no refusal");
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
