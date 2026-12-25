package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The gl-draw window census' cause-name table is frozen: the name at each
 * index is the label the census line files that cause under, parallel to
 * the {@code CAUSE_*} constants, so a writable array would let any holder
 * of the reference rename or reorder a cause after windows were counted
 * under it. The table is an unmodifiable list with the same names in the
 * same order, and the ledger still names every cause from it.
 */
class GlDrawWindowCensusFrozenCauseNamesContractTest {

    @Test
    void causeNamesAreFrozenInOrder() throws Exception {
        List<?> names = table("CAUSE_NAMES");
        assertEquals(List.of("other", "bind-framebuffer-main", "bind-framebuffer-target",
                "bind-framebuffer-raw", "texture-announce", "texture-lifetime", "batch-submit",
                "copy-order", "replay-offtarget", "clear-order", "refusal-order", "size",
                "raw-write-gate"), names);
        assertEquals(13, names.size());
        assertFrozen(names);
    }

    @Test
    void causeConstantsStayAlignedWithTheirNames() {
        assertEquals("other", GlDrawWindowCensus.CAUSE_NAMES.get(GlDrawWindowCensus.CAUSE_OTHER));
        assertEquals("bind-framebuffer-main",
                GlDrawWindowCensus.CAUSE_NAMES.get(GlDrawWindowCensus.CAUSE_BIND_FRAMEBUFFER_MAIN));
        assertEquals("size", GlDrawWindowCensus.CAUSE_NAMES.get(GlDrawWindowCensus.CAUSE_SIZE));
        assertEquals("raw-write-gate",
                GlDrawWindowCensus.CAUSE_NAMES.get(GlDrawWindowCensus.CAUSE_RAW_WRITE_GATE));

        GlDrawWindowCensus.Ledger ledger = new GlDrawWindowCensus.Ledger();
        for (int cause = 0; cause < GlDrawWindowCensus.CAUSE_NAMES.size(); cause++) {
            ledger.noteWindow(cause);
        }
        String line = ledger.windowLines(200).get(0);
        for (String name : GlDrawWindowCensus.CAUSE_NAMES) {
            assertTrue(line.contains(name + "=1"), "line names " + name + ": " + line);
        }
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = GlDrawWindowCensus.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(fieldName + " is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
