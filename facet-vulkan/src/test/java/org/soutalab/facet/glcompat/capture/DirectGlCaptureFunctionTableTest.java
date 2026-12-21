package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The capture function table split out of {@link DirectGlCaptureEntry} into
 * {@link DirectGlCaptureFunctionTable} (issue #449): the rows stay in
 * registration order, the name-to-id index agrees with the row positions,
 * out-of-range ids answer null, and the shared empty argument span is one
 * instance. These tests execute the production methods against the real
 * registered table and judge by the returned values. The entry's
 * delegating methods must answer with the same instances.
 */
final class DirectGlCaptureFunctionTableTest {

    @Test
    void tableIsRegisteredInOrderAndIndexedByName() {
        assertTrue(DirectGlCaptureFunctionTable.table().size() > 100);
        for (int i = 0; i < DirectGlCaptureFunctionTable.table().size(); i++) {
            GlFn row = DirectGlCaptureFunctionTable.table().get(i);
            assertEquals(Integer.valueOf(i), DirectGlCaptureFunctionTable.ids().get(row.name));
            assertSame(row, DirectGlCaptureFunctionTable.row(i));
        }
    }

    @Test
    void rowRefusesOutOfRangeIds() {
        assertNull(DirectGlCaptureFunctionTable.row(-1));
        assertNull(DirectGlCaptureFunctionTable.row(DirectGlCaptureFunctionTable.table().size()));
        assertNull(DirectGlCaptureEntry.row(-1));
    }

    @Test
    void emptyArgsIsOneSharedEmptySpan() {
        assertEquals(0, DirectGlCaptureFunctionTable.emptyArgs().length);
        assertSame(DirectGlCaptureFunctionTable.emptyArgs(), DirectGlCaptureFunctionTable.emptyArgs());
    }

    @Test
    void entryDelegatesToTheSameTable() {
        assertSame(DirectGlCaptureFunctionTable.table(), DirectGlCaptureEntry.table());
        assertSame(DirectGlCaptureFunctionTable.ids(), DirectGlCaptureEntry.ids());
        assertSame(DirectGlCaptureFunctionTable.row(0), DirectGlCaptureEntry.row(0));
    }
}
