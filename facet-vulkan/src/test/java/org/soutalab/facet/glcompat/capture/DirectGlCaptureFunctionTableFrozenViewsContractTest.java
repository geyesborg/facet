package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code table()} and {@code ids()} hand out the capture function table
 * and its name-to-id index - through the entry's public delegates, to any
 * caller. They used to be the live static tables themselves, so one
 * holder adding, removing or re-indexing a row desynced the index from
 * the rows dispatch resolves by id. The handed-out forms are now
 * unmodifiable views created once: registration still writes through the
 * backing tables during static initialisation, every caller sees the
 * same view instance, and no holder can move the installed table.
 */
final class DirectGlCaptureFunctionTableFrozenViewsContractTest {

    @Test
    void handedOutTableRefusesMutation() {
        // Touching the entry runs registration, as in the table test.
        assertTrue(DirectGlCaptureEntry.table().size() > 100);
        GlFn sentinel = new GlFn("glFrozenViewSentinel", (byte) 0, new byte[0], 0);
        try {
            assertThrows(UnsupportedOperationException.class,
                    () -> DirectGlCaptureFunctionTable.table().add(sentinel));
            // Same-value writes: refused by a frozen view, and harmless
            // to the shared table if they land on a live one.
            int last = DirectGlCaptureFunctionTable.table().size() - 1;
            GlFn lastRow = DirectGlCaptureFunctionTable.table().get(last);
            assertThrows(UnsupportedOperationException.class,
                    () -> DirectGlCaptureFunctionTable.table().set(last, lastRow));
        } finally {
            // Pre-fix the adds above land in the live table; put it back
            // so a failing run cannot poison the shared static table.
            try {
                DirectGlCaptureFunctionTable.table().remove(sentinel);
            } catch (UnsupportedOperationException expected) {
                // Frozen view: nothing landed, nothing to put back.
            }
        }
    }

    @Test
    void handedOutIndexRefusesMutation() {
        assertTrue(DirectGlCaptureEntry.ids().size() > 100);
        try {
            assertThrows(UnsupportedOperationException.class,
                    () -> DirectGlCaptureFunctionTable.ids().put("glFrozenViewSentinel", -1));
            String firstName = DirectGlCaptureFunctionTable.table().get(0).name;
            assertThrows(UnsupportedOperationException.class,
                    () -> DirectGlCaptureFunctionTable.ids().put(firstName, 0));
        } finally {
            try {
                DirectGlCaptureFunctionTable.ids().remove("glFrozenViewSentinel");
            } catch (UnsupportedOperationException expected) {
                // Frozen view: nothing landed, nothing to put back.
            }
        }
    }

    @Test
    void viewsStillAnswerTheRegisteredTable() {
        assertSame(DirectGlCaptureFunctionTable.table(), DirectGlCaptureEntry.table());
        assertSame(DirectGlCaptureFunctionTable.ids(), DirectGlCaptureEntry.ids());
        assertEquals(DirectGlCaptureFunctionTable.table().size(),
                DirectGlCaptureFunctionTable.ids().size());
        for (int i = 0; i < DirectGlCaptureFunctionTable.table().size(); i++) {
            GlFn row = DirectGlCaptureFunctionTable.table().get(i);
            assertEquals(Integer.valueOf(i), DirectGlCaptureFunctionTable.ids().get(row.name));
            assertSame(row, DirectGlCaptureFunctionTable.row(i));
        }
    }
}
