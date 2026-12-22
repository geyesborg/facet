package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code colorimg01} mapped onto {@code colortex1}: the leading-zero
 * spelling is not a defined image spelling (Iris defines colorimg0..15),
 * so a pack name spelled that way was stolen for the lighting target
 * instead of keeping its own name - the canonical-name rules elsewhere
 * refuse {@code colortex01} the same way. Leading-zero spellings pass
 * through unchanged; the defined spellings still map.
 */
class PackImageNamesLeadingZeroContractTest {

    @Test
    void leadingZeroSpellingsPassThrough() {
        assertEquals("colorimg01", PackImageNames.canonical("colorimg01"));
        assertEquals("colorimg00", PackImageNames.canonical("colorimg00"));
        assertEquals("colorimg07", PackImageNames.canonical("colorimg07"));
        assertFalse(PackImageNames.isStorageImageSpelling("colorimg01"));
        assertFalse(PackImageNames.isStorageImageSpelling("colorimg00"));
    }

    @Test
    void definedSpellingsStillMap() {
        assertEquals("colortex0", PackImageNames.canonical("colorimg0"));
        assertEquals("colortex1", PackImageNames.canonical("colorimg1"));
        assertEquals("colortex10", PackImageNames.canonical("colorimg10"));
        assertEquals("colortex15", PackImageNames.canonical("colorimg15"));
        assertEquals("colorimg16", PackImageNames.canonical("colorimg16"));
        assertTrue(PackImageNames.isStorageImageSpelling("colorimg1"));
    }
}
