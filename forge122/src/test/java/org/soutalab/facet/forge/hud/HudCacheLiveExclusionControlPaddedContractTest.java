package org.soutalab.facet.forge.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Token whitespace is ASCII: a control-padded live-exclusion name keeps
 * its pad and misses every element like an em-space pad already does,
 * instead of landing as the canonical exclusion because
 * {@code String.trim} removed the pad.
 */
class HudCacheLiveExclusionControlPaddedContractTest {

    @Test
    void controlPaddedNamesKeepTheirPad() {
        assertEquals("\u001cPOST_ALL",
                HudCacheController.normalizeLiveExclusion("\u001cPOST_ALL"));
        assertEquals("POST_ALL\u001d",
                HudCacheController.normalizeLiveExclusion("POST_ALL\u001d"));
        assertEquals("\u0001HOTBAR\u0001",
                HudCacheController.normalizeLiveExclusion(" \u0001hotbar\u0001 "));
        // A control-only entry is a (missing) name, not a blank one.
        assertEquals("\u001c", HudCacheController.normalizeLiveExclusion("\u001c"));
    }

    @Test
    void unicodePaddedNamesStillKeepTheirPad() {
        assertEquals("\u2003POST_ALL",
                HudCacheController.normalizeLiveExclusion("\u2003POST_ALL"));
        assertEquals("POST_ALL\u2003",
                HudCacheController.normalizeLiveExclusion("POST_ALL\u2003"));
    }

    @Test
    void canonicalAsciiPaddedLowercaseAndBlankAreUnchanged() {
        assertEquals("POST_ALL", HudCacheController.normalizeLiveExclusion("POST_ALL"));
        assertEquals("POST_ALL", HudCacheController.normalizeLiveExclusion(" post_all "));
        assertEquals("HOTBAR",
                HudCacheController.normalizeLiveExclusion("\t\n\u000bhotbar\u000c\r"));
        assertNull(HudCacheController.normalizeLiveExclusion(null));
        assertNull(HudCacheController.normalizeLiveExclusion(""));
        assertNull(HudCacheController.normalizeLiveExclusion("  "));
    }
}
