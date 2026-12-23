/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Numeric digits are ASCII: a Unicode-digit shadow numeric value
 * (update interval, rebuild-budget cap/target) falls back to the
 * default like a control-padded value already does, instead of
 * landing as canonical because {@code Integer.parseInt} accepts
 * Unicode digits through {@code Character.digit}. Canonical,
 * ASCII-padded, plus-signed, leading-zero, clamped and
 * non-positive spellings still parse as before.
 */
class ShadowNumericValuesUnicodeDigitContractTest {

    @Test
    void unicodeDigitIntervalFallsBackToDefault() {
        assertEquals(2, ShadowMapReuseController.parseInterval("\uff14"),
                "a fullwidth interval must fall back like a control-padded one");
        assertEquals(2, ShadowMapReuseController.parseInterval("\u0664"),
                "an Arabic-Indic interval must fall back like a control-padded one");
        assertEquals(2, ShadowMapReuseController.parseInterval("\u096a"),
                "a Devanagari interval must fall back like a control-padded one");
        assertEquals(2, ShadowMapReuseController.parseInterval("\uff10\uff14"));
        assertEquals(2, ShadowMapReuseController.parseInterval("0\uff14"),
                "a mixed ASCII/fullwidth interval must fall back");
        assertEquals(2, ShadowMapReuseController.parseInterval("+\uff14"),
                "a plus sign must not rescue a fullwidth interval");
        assertEquals(2, ShadowMapReuseController.parseInterval("-\uff14"),
                "a minus sign must not rescue a fullwidth interval into the clamp");
        assertEquals(2, ShadowMapReuseController.parseInterval(" \uff14 "),
                "ASCII padding must not rescue a fullwidth interval");
    }

    @Test
    void unicodeDigitPositiveIntFallsBackToDefault() {
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("\uff17", 99),
                "a fullwidth budget value must fall back like a control-padded one");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("\u0667", 99),
                "an Arabic-Indic budget value must fall back like a control-padded one");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("\u096d", 99),
                "a Devanagari budget value must fall back like a control-padded one");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("1\uff17", 99),
                "a mixed ASCII/fullwidth budget value must fall back");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("+\uff17", 99),
                "a plus sign must not rescue a fullwidth budget value");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("-\uff17", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt(" \uff17 ", 99),
                "ASCII padding must not rescue a fullwidth budget value");
    }

    @Test
    void canonicalAsciiPaddedClampedAndMalformedAreUnchanged() {
        assertEquals(4, ShadowMapReuseController.parseInterval("4"));
        assertEquals(3, ShadowMapReuseController.parseInterval(" 3 "));
        assertEquals(5, ShadowMapReuseController.parseInterval("\t\n\u000b9\f\r"));
        assertEquals(4, ShadowMapReuseController.parseInterval("+4"));
        assertEquals(4, ShadowMapReuseController.parseInterval("04"));
        assertEquals(1, ShadowMapReuseController.parseInterval("0"));
        assertEquals(1, ShadowMapReuseController.parseInterval("-3"));
        assertEquals(2, ShadowMapReuseController.parseInterval(null));
        assertEquals(2, ShadowMapReuseController.parseInterval(""));
        assertEquals(2, ShadowMapReuseController.parseInterval("abc"));
        assertEquals(2, ShadowMapReuseController.parseInterval("9999999999"));
        assertEquals(2, ShadowMapReuseController.parseInterval("\u001c4"),
                "a control-padded interval still falls back");
        assertEquals(2, ShadowMapReuseController.parseInterval("\u20034"),
                "an em-space-padded interval still falls back");
        assertEquals(7, ShadowMapReuseController.parsePositiveInt("7", 99));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt(" 7 ", 99));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt("\t7\n", 99));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt("+7", 99));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt("07", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("0", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("-7", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt(null, 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("abc", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("9999999999", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("\u001c7", 99),
                "a control-padded budget value still falls back");
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("7\u2003", 99),
                "an em-space-padded budget value still falls back");
    }
}
