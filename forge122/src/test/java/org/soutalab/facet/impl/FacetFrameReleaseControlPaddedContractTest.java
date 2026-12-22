package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Control-padded frame-release exclusion tokens: token whitespace is ASCII, so a control pad keeps
 * its pad and matches no icon name, like an em-space pad, instead of landing as the canonical
 * exclusion substring.
 */
class FacetFrameReleaseControlPaddedContractTest {

    @Test
    void aControlPaddedTokenKeepsItsPad() {
        assertArrayEquals(new String[] {"\u001czombie", "skeleton\u001d", "\u0001creeper"},
                FacetFrameRelease.parseExcluded("\u001czombie,skeleton\u001d,\u0001creeper"));
    }

    @Test
    void anAsciiPaddedTokenStillLandsAsCanonical() {
        assertArrayEquals(new String[] {"zombie", "skeleton"},
                FacetFrameRelease.parseExcluded(" \tzombie\r\n,\u000bskeleton\f"));
    }

    @Test
    void emptyAndUnicodePaddedTokensAreUnchanged() {
        assertArrayEquals(new String[0], FacetFrameRelease.parseExcluded(""));
        assertArrayEquals(new String[] {"\u2003zombie", "skeleton\u00a0"},
                FacetFrameRelease.parseExcluded("\u2003zombie,skeleton\u00a0, ,"));
    }
}
