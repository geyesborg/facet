package org.soutalab.facet.forge.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Case folding is ASCII-only: a long-s or dotless-i live-exclusion name
 * keeps its spelling and misses every element, instead of landing as
 * the canonical exclusion because {@code String.toUpperCase} folded
 * U+017F to {@code S} and U+0131 to {@code I}.
 */
class HudCacheLiveExclusionUnicodeFoldContractTest {

    @Test
    void unicodeFoldedNamesKeepTheirSpelling() {
        assertEquals("PO\u017fT_ALL",
                HudCacheController.normalizeLiveExclusion("po\u017ft_all"));
        assertEquals("V\u0131GNETTE",
                HudCacheController.normalizeLiveExclusion("v\u0131gnette"));
        assertEquals("CRO\u017f\u017fHAIR\u017f",
                HudCacheController.normalizeLiveExclusion("cro\u017f\u017fhair\u017f"));
    }

    @Test
    void canonicalAsciiAnyCasePaddedAndBlankAreUnchanged() {
        assertEquals("POST_ALL", HudCacheController.normalizeLiveExclusion("POST_ALL"));
        assertEquals("POST_ALL", HudCacheController.normalizeLiveExclusion(" post_all "));
        assertEquals("HOTBAR",
                HudCacheController.normalizeLiveExclusion("\t\n\u000bhotbar\u000c\r"));
        assertEquals("VIGNETTE", HudCacheController.normalizeLiveExclusion("vignette"));
        assertNull(HudCacheController.normalizeLiveExclusion(null));
        assertNull(HudCacheController.normalizeLiveExclusion(""));
        assertNull(HudCacheController.normalizeLiveExclusion("  "));
    }

    @Test
    void controlPaddedNamesStillKeepTheirPad() {
        assertEquals("\u001cPOST_ALL",
                HudCacheController.normalizeLiveExclusion("\u001cPOST_ALL"));
        assertEquals("\u0001HOTBAR\u0001",
                HudCacheController.normalizeLiveExclusion(" \u0001hotbar\u0001 "));
    }
}
