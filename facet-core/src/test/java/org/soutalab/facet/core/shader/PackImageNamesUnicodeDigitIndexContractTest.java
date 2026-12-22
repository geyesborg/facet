package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The storage-image index is written with ASCII digits: a Unicode-digit
 * index is not a defined spelling, so it passes through unchanged like an
 * out-of-range or non-numeric suffix instead of landing as a render target.
 */
class PackImageNamesUnicodeDigitIndexContractTest {

    @Test
    void unicodeDigitIndicesPassThroughUnchanged() {
        assertEquals("colorimg\u0661", PackImageNames.canonical("colorimg\u0661"));
        assertEquals("colorimg\uFF11\uFF15", PackImageNames.canonical("colorimg\uFF11\uFF15"));
        assertEquals("shadowcolorimg\u0667",
                PackImageNames.canonical("shadowcolorimg\u0667"));
        assertEquals("colorimg1\u0665", PackImageNames.canonical("colorimg1\u0665"));
        assertFalse(PackImageNames.isStorageImageSpelling("colorimg\u0661"));
    }

    @Test
    void canonicalSpellingsStillMap() {
        assertEquals("colortex0", PackImageNames.canonical("colorimg0"));
        assertEquals("colortex15", PackImageNames.canonical("colorimg15"));
        assertEquals("shadowcolor7", PackImageNames.canonical("shadowcolorimg7"));
        assertTrue(PackImageNames.isStorageImageSpelling("colorimg15"));
    }

    @Test
    void outOfRangeAndMalformedSuffixesStillPassThrough() {
        assertEquals("colorimg16", PackImageNames.canonical("colorimg16"));
        assertEquals("shadowcolorimg8", PackImageNames.canonical("shadowcolorimg8"));
        assertEquals("colorimgx", PackImageNames.canonical("colorimgx"));
        assertEquals("colorimg", PackImageNames.canonical("colorimg"));
    }
}
