package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The append-census family-name table is frozen in family-index order: the
 * readout labels each accumulator row by position, so a holder rewriting an
 * entry must not silently relabel every later window's census line.
 */
class AppendCensusFrozenFamilyNamesContractTest {

    @Test
    void namesAreExactAndInFamilyIndexOrder() {
        assertEquals(List.of("appReserve", "appCopyPlain", "appCopyXform",
                "appIndex", "appAlphaScan"), AppendCensus.FAMILY_NAMES);
        assertEquals(AppendCensus.FAMILIES, AppendCensus.FAMILY_NAMES.size());
        assertEquals("appReserve", AppendCensus.FAMILY_NAMES.get(AppendCensus.APP_RESERVE));
        assertEquals("appCopyPlain", AppendCensus.FAMILY_NAMES.get(AppendCensus.APP_COPY_PLAIN));
        assertEquals("appCopyXform", AppendCensus.FAMILY_NAMES.get(AppendCensus.APP_COPY_XFORM));
        assertEquals("appIndex", AppendCensus.FAMILY_NAMES.get(AppendCensus.APP_INDEX));
        assertEquals("appAlphaScan", AppendCensus.FAMILY_NAMES.get(AppendCensus.APP_ALPHA_SCAN));
    }

    @Test
    void writesThroughTheHandedOutTableRefuse() {
        assertThrows(UnsupportedOperationException.class,
                () -> AppendCensus.FAMILY_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> AppendCensus.FAMILY_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> AppendCensus.FAMILY_NAMES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> AppendCensus.FAMILY_NAMES.clear());
    }

    @Test
    void readoutLabelsRowsInTableOrder() {
        String line = AppendCensus.summaryLineAndReset(1L);
        int previous = -1;
        for (String name : AppendCensus.FAMILY_NAMES) {
            int at = line.indexOf(name + "=");
            assertTrue(at > previous, line);
            previous = at;
        }
    }
}
