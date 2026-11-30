package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;

import java.net.MalformedURLException;
import java.net.URL;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The known-competitor table's original membership (rewrite-regression audit pre-0.2 item P15).
 *
 * <p>The refusal at startup is only as good as the table behind it: each entry is a marker class
 * resource, the mod's name, and what it replaces. The table has grown since (Phosphor, the
 * Celeritas addons, Actinium, Demonica), but the eight refusals the 0.2.5 line shipped -
 * OptiFine, Vintagium and Relictium from the release itself, plus Custom Loading Screen,
 * SmoothFont, Gnetum, Nothirium and Naughthirium from its compatibility notes - are the floor:
 * if one of them silently fell out of the table, the mod it names would load alongside and the
 * failure would return as an opaque crash in the renderer instead of a named refusal. These
 * tests drive the real {@link CeltiumCompetitors#check} with a class loader that reports
 * exactly the original markers, so the table, the lookup and the refusal message are all
 * exercised; a loader reporting nothing must not refuse.
 */
class CeltiumCompetitorsKnownTableContractTest {

    /** {marker class resource, the name the refusal message must carry} for the original eight. */
    private static final String[][] ORIGINAL_EIGHT = {
            {"alexiil/mc/mod/load/coremod/ClsPlugin.class", "Custom Loading Screen"},
            {"bre/smoothfont/FontRendererHook.class", "SmoothFont"},
            {"me/decce/gnetum/FramebufferManager.class", "Gnetum"},
            {"meldexun/nothirium/mc/Nothirium.class", "Nothirium"},
            {"zone/rong/naughthirium/Naughthirium.class", "Naughthirium"},
            {"optifine/OptiFineClassTransformer.class", "OptiFine"},
            {"me/jellysquid/mods/sodium/client/SodiumClientMod.class", "Vintagium"},
            {"io/themade4/relictium/Relictium.class", "Relictium"},
    };

    @Test
    void theOriginalEightAreAllStillRefusedByName() {
        ClassLoader loader = new ClassLoader(null) {
            @Override
            public URL getResource(String name) {
                for (String[] entry : ORIGINAL_EIGHT) {
                    if (entry[0].equals(name)) {
                        return markerUrl(name);
                    }
                }
                return null;
            }
        };
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> CeltiumCompetitors.check(loader),
                "an instance carrying the original eight competitors is refused at startup");
        for (String[] entry : ORIGINAL_EIGHT) {
            // Each refusal line is "- <mod name> (<modid>): replaces ...", so the name is
            // matched at the line's head; that also keeps Nothirium and Naughthirium distinct.
            assertTrue(refusal.getMessage().contains("- " + entry[1]),
                    "the refusal names " + entry[1] + " (marker " + entry[0] + ")");
        }
    }

    @Test
    void anInstanceWithoutThemIsNotRefused() {
        ClassLoader empty = new ClassLoader(null) {
            @Override
            public URL getResource(String name) {
                return null;
            }
        };
        assertDoesNotThrow(() -> CeltiumCompetitors.check(empty),
                "no marker resources on the classpath means no refusal");
    }

    private static URL markerUrl(String resource) {
        try {
            return new URL("file:/instance/mods/competitor.jar/" + resource);
        } catch (MalformedURLException e) {
            throw new AssertionError(e);
        }
    }
}
