/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Token whitespace is ASCII: a control-padded shadow numeric value
 * (update interval, rebuild-budget cap/target) falls back to the
 * default like an em-space pad already does, instead of landing as
 * canonical because {@code String.trim} removed the pad. The
 * neighbouring switch parser already ASCII-trims.
 */
class ShadowNumericValuesControlPaddedContractTest {

    @Test
    void controlPaddedValuesFallBackToDefault() {
        assertEquals(2, ShadowMapReuseController.parseInterval("\u001c4"));
        assertEquals(2, ShadowMapReuseController.parseInterval("4\u001d"));
        assertEquals(2, ShadowMapReuseController.parseInterval(" \u00013 "));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("\u001c7", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("7\u001f", 99));
    }

    @Test
    void unicodePaddedValuesStillFallBackToDefault() {
        assertEquals(2, ShadowMapReuseController.parseInterval("\u20034"));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("7\u2003", 99));
    }

    @Test
    void canonicalAsciiPaddedClampedAndMalformedAreUnchanged() {
        assertEquals(4, ShadowMapReuseController.parseInterval("4"));
        assertEquals(3, ShadowMapReuseController.parseInterval(" 3 "));
        assertEquals(5, ShadowMapReuseController.parseInterval("\t\n\u000b9\f\r"));
        assertEquals(1, ShadowMapReuseController.parseInterval("0"));
        assertEquals(2, ShadowMapReuseController.parseInterval(null));
        assertEquals(2, ShadowMapReuseController.parseInterval(""));
        assertEquals(2, ShadowMapReuseController.parseInterval("abc"));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt("7", 99));
        assertEquals(7, ShadowMapReuseController.parsePositiveInt(" 7 ", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("0", 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt(null, 99));
        assertEquals(99, ShadowMapReuseController.parsePositiveInt("abc", 99));
    }
}
