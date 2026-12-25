package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Registration into the capture function table runs once, from the entry's
 * static initialiser, and {@code finishRegistration} then builds the
 * name-to-id index over exactly those rows. The handed-out views already
 * refuse mutation, but registration itself stayed reachable afterwards
 * through the entry's public {@code fn()} door: a late row landed in the
 * table with no index entry, so name dispatch missed a row {@code row(id)}
 * answered and the two handed-out sizes disagreed. Registration now closes
 * when the index is built - a late {@code fn()} and a second finish both
 * refuse, and the installed table is unchanged either way.
 */
final class DirectGlCaptureFunctionTableFrozenRegistrationContractTest {

    @Test
    void lateRegistrationRefusesAndLeavesTableUnchanged() {
        // Touching the entry runs registration and finishes it, as in the
        // frozen-views test.
        int rows = DirectGlCaptureEntry.table().size();
        int indexed = DirectGlCaptureEntry.ids().size();
        assertTrue(rows > 100);
        assertEquals(rows, indexed);
        GlFn lastRow = DirectGlCaptureFunctionTable.row(rows - 1);

        assertThrows(IllegalStateException.class,
                () -> DirectGlCaptureEntry.fn("glFrozenRegistrationSentinel", (byte) 0, 0));

        assertEquals(rows, DirectGlCaptureEntry.table().size());
        assertEquals(indexed, DirectGlCaptureEntry.ids().size());
        assertFalse(DirectGlCaptureEntry.ids().containsKey("glFrozenRegistrationSentinel"));
        assertSame(lastRow, DirectGlCaptureFunctionTable.row(rows - 1));
    }

    @Test
    void secondFinishRegistrationRefuses() {
        int rows = DirectGlCaptureEntry.table().size();
        assertTrue(rows > 100);

        assertThrows(IllegalStateException.class,
                DirectGlCaptureFunctionTable::finishRegistration);

        assertEquals(rows, DirectGlCaptureEntry.table().size());
        assertEquals(rows, DirectGlCaptureEntry.ids().size());
    }

    @Test
    void finishedTableStillAnswersEveryRowByNameAndId() {
        int rows = DirectGlCaptureEntry.table().size();
        assertTrue(rows > 100);
        assertEquals(rows, DirectGlCaptureEntry.ids().size());
        for (int i = 0; i < rows; i++) {
            GlFn row = DirectGlCaptureFunctionTable.row(i);
            assertSame(row, DirectGlCaptureEntry.table().get(i));
            assertEquals(Integer.valueOf(i), DirectGlCaptureEntry.ids().get(row.name));
        }
    }
}
