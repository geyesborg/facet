package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A control-padded probe entry ({@code -Dfacet.debug.probes=\u001cfoo})
 * is not the canonical spelling: probe whitespace is ASCII, so it
 * misses like an em-space pad instead of landing through
 * {@code String.trim}.
 */
class FacetDebugFlagsControlPaddedProbeContractTest {

    @Test
    void controlPaddedEntriesMiss() {
        assertNull(FacetDebugFlags.lookupProbeToken("\u001cfoo", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("foo\u001d", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("\u0001foo=true", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("foo\u001f=true", "foo"));
        assertEquals("\u001dtrue",
                FacetDebugFlags.lookupProbeToken("foo=\u001dtrue", "foo"));
        assertEquals("true\u001e",
                FacetDebugFlags.lookupProbeToken("foo=true\u001e", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("\u2003foo", "foo"));
        assertEquals("\u2003true",
                FacetDebugFlags.lookupProbeToken("foo=\u2003true", "foo"));
    }

    @Test
    void canonicalAndAsciiPaddedAreUnchanged() {
        assertEquals("true", FacetDebugFlags.lookupProbeToken("foo", "foo"));
        assertEquals("true", FacetDebugFlags.lookupProbeToken("foo=true", "foo"));
        assertEquals("true", FacetDebugFlags.lookupProbeToken(" foo = true ", "foo"));
        assertEquals("true", FacetDebugFlags.lookupProbeToken("\tfoo\r\n=\u000btrue\f", "foo"));
        assertEquals("first",
                FacetDebugFlags.lookupProbeToken("foo=first,foo=second", "foo"));
        assertEquals("true", FacetDebugFlags.lookupProbeToken(",foo,", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("bar", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken("", "foo"));
        assertNull(FacetDebugFlags.lookupProbeToken(null, "foo"));
    }
}
