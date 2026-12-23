package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The documented {@code -Dfacet.releaseTextureCpuData.exclude=name,name}
 * exclusion list must be read directly, not only as a
 * {@code facet.debug.probes} token: the probe-only read silently ignored
 * the direct form, so no icon name was ever excluded by it and the named
 * sprites' CPU data was released anyway. Drives the pure selection seam
 * the exclusion list initialises through, composed with the token parser:
 * a non-blank direct value wins, an ASCII-blank direct value falls
 * through to the probe token, and probe-only configurations resolve
 * exactly as before.
 */
class FacetFrameReleaseExcludeDirectPropertyContractTest {

    private static String[] excluded(String direct, String probe) {
        return FacetFrameRelease.parseExcluded(FacetFrameRelease.selectExcludeProp(direct, probe));
    }

    @Test
    void directListWinsOverProbeToken() {
        assertArrayEquals(new String[] {"tinkers", "botania"},
                excluded("tinkers,botania", "probeonly"));
        assertArrayEquals(new String[] {"tinkers"}, excluded("tinkers", "probeonly"));
        assertEquals(" tinkers , botania ",
                FacetFrameRelease.selectExcludeProp(" tinkers , botania ", "probeonly"));
        assertArrayEquals(new String[] {"tinkers", "botania"},
                excluded(" tinkers , botania ", "probeonly"));
    }

    @Test
    void probeOnlyConfigurationsResolveAsBefore() {
        assertArrayEquals(new String[] {"tinkers", "botania"}, excluded(null, "tinkers,botania"));
        assertArrayEquals(new String[0], excluded(null, ""));
        assertArrayEquals(new String[0], excluded(null, null));
    }

    @Test
    void asciiBlankDirectValueFallsThroughToProbe() {
        for (String blank : new String[] {"", " ", "\t\r\n", "\u000b\f"}) {
            assertArrayEquals(new String[] {"tinkers"}, excluded(blank, "tinkers"), blank);
            assertArrayEquals(new String[0], excluded(blank, null), blank);
        }
    }

    @Test
    void presentDirectValueThatParsesEmptyStillWins() {
        // A written direct list with no tokens is an explicit empty list:
        // it clears the probe token's exclusions instead of falling back.
        for (String empty : new String[] {",", " , ,", ",,"}) {
            assertArrayEquals(new String[0], excluded(empty, "tinkers"), empty);
        }
    }

    @Test
    void nonAsciiPaddedTokenIsKeptVerbatimAndMatchesNothing() {
        // Token whitespace is ASCII: an em-space or control pad is part of
        // the token, so it cannot land as the canonical icon-name substring.
        assertArrayEquals(new String[] {"\u2003tinkers"}, excluded("\u2003tinkers", null));
        assertArrayEquals(new String[] {"\u0001tinkers"}, excluded("\u0001tinkers", null));
    }
}
