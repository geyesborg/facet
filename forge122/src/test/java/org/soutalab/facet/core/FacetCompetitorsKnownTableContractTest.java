package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The known-competitor table's original membership (rewrite-regression audit pre-0.2 item P15).
 *
 * <p>The refusal at startup is only as good as the table behind it: each entry is a marker class
 * resource, the mod's name, and what it replaces. The table has grown since (Phosphor, the
 * Celeritas addons, Demonica), but the eight refusals the 0.2.5 line shipped -
 * OptiFine, Vintagium and Relictium from the release itself, plus Custom Loading Screen,
 * SmoothFont, Gnetum, Nothirium and Naughthirium from its compatibility notes - are the floor:
 * if one of them silently fell out of the table, the mod it names would load alongside and the
 * failure would return as an opaque crash in the renderer instead of a named refusal.
 *
 * <p>Seven of the eight markers are pinned literally below and driven through the real
 * {@link FacetCompetitors#check} with a class loader that reports exactly those resources.
 * Vintagium's marker is the exception: its package is one of the banned identifiers of the
 * Celeritas zero-code check, which permits that string only inside the table block itself, so
 * the test takes the marker from the table (read reflectively) and pins everything about the
 * entry that may be written outside the table - its name, its reason, its marker's class name,
 * and the refusal the marker produces end to end.
 */
class FacetCompetitorsKnownTableContractTest {

    /** {marker class resource, the name the refusal message must carry} for seven of the eight. */
    private static final String[][] ORIGINAL_SEVEN = {
            {"alexiil/mc/mod/load/coremod/ClsPlugin.class", "Custom Loading Screen"},
            {"bre/smoothfont/FontRendererHook.class", "SmoothFont"},
            {"me/decce/gnetum/FramebufferManager.class", "Gnetum"},
            {"meldexun/nothirium/mc/Nothirium.class", "Nothirium"},
            {"zone/rong/naughthirium/Naughthirium.class", "Naughthirium"},
            {"optifine/OptiFineClassTransformer.class", "OptiFine"},
            {"io/themade4/relictium/Relictium.class", "Relictium"},
    };

    private static final String[] ORIGINAL_EIGHT_NAMES = {
            "Custom Loading Screen", "SmoothFont", "Gnetum", "Nothirium",
            "Naughthirium", "OptiFine", "Vintagium", "Relictium",
    };

    @Test
    void theOriginalSevenAreAllStillRefusedByName() {
        ClassLoader loader = loaderReporting(markersOf(ORIGINAL_SEVEN));
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> FacetCompetitors.check(loader),
                "an instance carrying the original competitors is refused at startup");
        for (String[] entry : ORIGINAL_SEVEN) {
            // Each refusal line is "- <mod name> (<modid>): replaces ...", so the name is
            // matched at the line's head; that also keeps Nothirium and Naughthirium distinct.
            assertTrue(refusal.getMessage().contains("- " + entry[1]),
                    "the refusal names " + entry[1] + " (marker " + entry[0] + ")");
        }
    }

    @Test
    void theTableStillCarriesAllEightOriginalEntriesWithReasons() throws Exception {
        List<List<String>> known = knownTable();
        for (String name : ORIGINAL_EIGHT_NAMES) {
            List<String> entry = entryNamed(known, name);
            assertNotNull(entry, "the table still carries " + name);
            assertFalse(entry.get(0).isBlank(), name + " still has a marker class resource");
            assertFalse(entry.get(2).isBlank(), name + " still says what it replaces");
        }
    }

    @Test
    void vintagiumsEntryIsPinnedAsFarAsTheZeroCodeCheckAllows() throws Exception {
        List<String> entry = entryNamed(knownTable(), "Vintagium");
        assertNotNull(entry, "the table still carries Vintagium");
        assertTrue(entry.get(0).endsWith("/SodiumClientMod.class"),
                "Vintagium's marker is still its @Mod class resource");
        assertTrue(entry.get(2).contains("terrain renderer"),
                "Vintagium's reason still names the terrain renderer it replaces");
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> FacetCompetitors.check(loaderReporting(Set.of(entry.get(0)))),
                "a classpath carrying Vintagium's marker is refused");
        assertTrue(refusal.getMessage().contains("- Vintagium"),
                "the refusal names Vintagium");
    }

    @Test
    void anInstanceWithoutThemIsNotRefused() {
        assertDoesNotThrow(() -> FacetCompetitors.check(loaderReporting(Set.of())),
                "no marker resources on the classpath means no refusal");
    }

    private static Set<String> markersOf(String[][] entries) {
        Set<String> markers = new HashSet<>();
        for (String[] entry : entries) {
            markers.add(entry[0]);
        }
        return markers;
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

    private static List<String> entryNamed(List<List<String>> known, String name) {
        for (List<String> entry : known) {
            if (entry.get(1).startsWith(name)) {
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
