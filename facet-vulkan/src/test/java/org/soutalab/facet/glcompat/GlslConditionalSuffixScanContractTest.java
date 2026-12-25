package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A {@code #if} integer literal's suffix run and digit separators are
 * scanned in place instead of compiling a regex and copying the token
 * twice per literal. The rulings are the old reading's exactly: the
 * trailing {@code uUlL} run goes first and separators second, so
 * {@code 1'000u} reads as 1000 while a quote after the suffix
 * ({@code 1u'}) leaves the suffix in the digit string and refuses.
 */
class GlslConditionalSuffixScanContractTest {

    private static long value(String expression) {
        return CompatShaderTransformer.conditionalExpressionValue(expression, Map.of(), 330);
    }

    @Test
    void suffixRunsStripInEveryCaseAndLength() {
        assertEquals(42, value("42"));
        assertEquals(42, value("42u"));
        assertEquals(42, value("42U"));
        assertEquals(42, value("42l"));
        assertEquals(42, value("42L"));
        assertEquals(42, value("42ull"));
        assertEquals(42, value("42LLU"));
        assertEquals(42, value("42UlUl"));
        assertEquals(0, value("0u"));
        assertEquals(31, value("0x1Full"));
        assertEquals(8, value("010u"));
    }

    @Test
    void separatorsStripBeforeTheSuffixReading() {
        assertEquals(1000, value("1'000"));
        assertEquals(1000, value("1'000u"));
        assertEquals(1000, value("1''000"));
        assertEquals(31, value("0x1'full"));
        assertEquals(1, value("1'u"));
    }

    @Test
    void quoteAfterSuffixStillRefuses() {
        // The suffix run is stripped first; a trailing quote means no
        // suffix run was at the end, so the suffix stays in the digits.
        assertThrows(IllegalArgumentException.class, () -> value("1u'"));
        assertThrows(IllegalArgumentException.class, () -> value("1'u'"));
        assertThrows(IllegalArgumentException.class, () -> value("1uu'uu"));
        assertThrows(IllegalArgumentException.class, () -> value("1u'2"));
        assertThrows(IllegalArgumentException.class, () -> value("1ul2"));
        assertThrows(IllegalArgumentException.class, () -> value("0xu"));
    }
}
