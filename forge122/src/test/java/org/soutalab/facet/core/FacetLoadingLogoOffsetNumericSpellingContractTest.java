/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Numeric spelling of the splash {@code logoOffset} value: plain ASCII
 * digits (a leading {@code -} only before a non-zero value) land, while a
 * plus-signed or Unicode-digit spelling falls back to 0 like the
 * control-padded and garbled values beside it, instead of landing as the
 * canonical offset through {@code Integer.parseInt}'s
 * {@code Character.digit} decoding.
 */
class FacetLoadingLogoOffsetNumericSpellingContractTest {

    @Test
    void plusSignedAndUnicodeDigitSpellingsFallBack() {
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("+12"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("+0"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("-0"));
        // Arabic-Indic and fullwidth spellings of 12, and a mixed form.
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("١٢"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("１２"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("-١٢"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("1٢"));
    }

    @Test
    void plainSpellingsAndExistingFallbacksAreUnchanged() {
        assertEquals(12, FacetLoadingProgress.logoOffsetValue("12"));
        assertEquals(12, FacetLoadingProgress.logoOffsetValue(" 12 "));
        assertEquals(12, FacetLoadingProgress.logoOffsetValue("012"));
        assertEquals(-3, FacetLoadingProgress.logoOffsetValue("-3"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("0"));
        assertEquals(Integer.MAX_VALUE, FacetLoadingProgress.logoOffsetValue("2147483647"));
        assertEquals(Integer.MIN_VALUE, FacetLoadingProgress.logoOffsetValue("-2147483648"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("2147483648"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue(""));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("-"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("abc"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("\u000112"));
    }
}
