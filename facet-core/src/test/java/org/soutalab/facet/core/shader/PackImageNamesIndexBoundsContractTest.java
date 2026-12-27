package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The index-bounds contract for {@link PackImageNames#canonical}: the
 * one-or-two-digit index after {@code colorimg} / {@code shadowcolorimg}
 * is read in place, with exactly the ruling the copied-suffix parse
 * gave - in-range canonical indices map, and every other suffix
 * (empty, three digits, leading zero, signed, padded, non-ASCII digit,
 * out of range) passes through unchanged.
 */
class PackImageNamesIndexBoundsContractTest {

    @Test
    void everyInRangeIndexMaps() {
        for (int i = 0; i <= PackImageNames.MAX_COLOR_IMAGE_INDEX; i++) {
            assertEquals("colortex" + i, PackImageNames.canonical("colorimg" + i));
            assertTrue(PackImageNames.isStorageImageSpelling("colorimg" + i));
        }
        for (int i = 0; i <= PackImageNames.MAX_SHADOW_COLOR_IMAGE_INDEX; i++) {
            assertEquals("shadowcolor" + i,
                    PackImageNames.canonical("shadowcolorimg" + i));
            assertTrue(PackImageNames.isStorageImageSpelling("shadowcolorimg" + i));
        }
    }

    @Test
    void outOfRangeIndicesPassThrough() {
        assertEquals("colorimg16", PackImageNames.canonical("colorimg16"));
        assertEquals("colorimg99", PackImageNames.canonical("colorimg99"));
        assertEquals("shadowcolorimg8", PackImageNames.canonical("shadowcolorimg8"));
        assertEquals("shadowcolorimg15", PackImageNames.canonical("shadowcolorimg15"));
        assertFalse(PackImageNames.isStorageImageSpelling("colorimg16"));
        assertFalse(PackImageNames.isStorageImageSpelling("shadowcolorimg8"));
    }

    @Test
    void malformedSuffixesPassThrough() {
        String[] names = {
                "colorimg", "colorimg0x", "colorimgx0", "colorimg100",
                "colorimg01", "colorimg00", "colorimg-1", "colorimg+1",
                "colorimg 1", "colorimg1 ", "colorimg\uFF11",
                "colorimg\u0661", "shadowcolorimg", "shadowcolorimg07",
                "shadowcolorimg000", "Colorimg1", "COLORIMG1",
                "xcolorimg1", "colorimg1x",
        };
        for (String name : names) {
            assertEquals(name, PackImageNames.canonical(name), name);
            assertFalse(PackImageNames.isStorageImageSpelling(name), name);
        }
    }

    @Test
    void unrelatedAndNullPassThrough() {
        assertEquals("colortex1", PackImageNames.canonical("colortex1"));
        assertEquals("shadowcolor1", PackImageNames.canonical("shadowcolor1"));
        assertEquals("", PackImageNames.canonical(""));
        assertNull(PackImageNames.canonical(null));
        assertFalse(PackImageNames.isStorageImageSpelling(null));
    }
}
