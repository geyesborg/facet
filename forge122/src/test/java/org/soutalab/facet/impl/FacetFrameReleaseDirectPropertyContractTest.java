package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The documented {@code -Dfacet.releaseTextureCpuData} switch must be read
 * directly, not only as a {@code facet.debug.probes} token: the probe-only
 * read silently ignored the direct form, so {@code =false} never blocked
 * the auto-release and {@code =true} never forced it. Drives the pure
 * selection seam the flag initialises through, composed with the explicit
 * on/off helpers: a non-blank direct value wins, an ASCII-blank direct
 * value falls through to the probe token, and probe-only configurations
 * resolve exactly as before.
 */
class FacetFrameReleaseDirectPropertyContractTest {

    @Test
    void directValueWinsOverProbeToken() {
        String off = FacetFrameRelease.selectReleaseProp("false", "true");
        assertTrue(FacetFrameRelease.releaseExplicitOff(off));
        assertFalse(FacetFrameRelease.releaseExplicitOn(off));
        String on = FacetFrameRelease.selectReleaseProp("true", "false");
        assertTrue(FacetFrameRelease.releaseExplicitOn(on));
        assertFalse(FacetFrameRelease.releaseExplicitOff(on));
        assertEquals(" false ", FacetFrameRelease.selectReleaseProp(" false ", "true"));
        assertEquals("1", FacetFrameRelease.selectReleaseProp("1", "0"));
    }

    @Test
    void probeOnlyConfigurationsResolveAsBefore() {
        assertEquals("false", FacetFrameRelease.selectReleaseProp(null, "false"));
        assertEquals("true", FacetFrameRelease.selectReleaseProp(null, "true"));
        assertEquals("", FacetFrameRelease.selectReleaseProp(null, null));
        String auto = FacetFrameRelease.selectReleaseProp(null, null);
        assertFalse(FacetFrameRelease.releaseExplicitOn(auto));
        assertFalse(FacetFrameRelease.releaseExplicitOff(auto));
    }

    @Test
    void asciiBlankDirectValueFallsThroughToProbe() {
        for (String blank : new String[] {"", " ", "\t\r\n", "\u000b\f"}) {
            assertEquals("false", FacetFrameRelease.selectReleaseProp(blank, "false"), blank);
            assertEquals("", FacetFrameRelease.selectReleaseProp(blank, null), blank);
        }
    }

    @Test
    void presentButUnrecognisedDirectValueStillWinsAndStaysAuto() {
        for (String value : new String[] {"yes", "off", "2", "fal\u017fe",
                "\u0001", "\u2003", "\u0001false", "false\u2003"}) {
            String selected = FacetFrameRelease.selectReleaseProp(value, "false");
            assertEquals(value, selected, value);
            assertFalse(FacetFrameRelease.releaseExplicitOn(selected), value);
            assertFalse(FacetFrameRelease.releaseExplicitOff(selected), value);
        }
    }
}
