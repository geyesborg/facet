package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The capture function table's name index must cover every row exactly
 * once: the frozen-registration contract already pins rows == indexed for
 * the installed table. A duplicate name registered before
 * {@code finishRegistration} broke that silently - the index put
 * overwrote the earlier row, so name dispatch resolved only the later
 * row while {@code row(id)} still answered the earlier one. Finishing
 * registration now refuses a duplicate, naming both rows, and installs
 * no partial index.
 *
 * <p>The installed table is static and already finished (or not yet
 * registered, depending on test order), so each test snapshots the three
 * static fields, runs registration from empty, and restores the snapshot
 * exactly - the installed table is unchanged either way.
 */
final class DirectGlCaptureFunctionTableDuplicateNameContractTest {

    @Test
    void duplicateNameRefusesAndInstallsNoPartialIndex() throws Exception {
        Snapshot snapshot = Snapshot.take();
        try {
            snapshot.clearForRegistration();
            DirectGlCaptureFunctionTable.register("glDuplicateNameSentinel", (byte) 0, 1);
            DirectGlCaptureFunctionTable.register("glDistinctNameSentinel", (byte) 0, 2);
            DirectGlCaptureFunctionTable.register("glDuplicateNameSentinel", (byte) 0, 3);

            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    DirectGlCaptureFunctionTable::finishRegistration);

            assertTrue(refused.getMessage().contains("glDuplicateNameSentinel"),
                    refused.getMessage());
            assertTrue(refused.getMessage().contains("rows 0 and 2"), refused.getMessage());
            assertTrue(DirectGlCaptureFunctionTable.ids().isEmpty(),
                    "a refused finish must not install a partial index");
        } finally {
            snapshot.restore();
        }
        assertEquals(snapshot.rows, DirectGlCaptureFunctionTable.table().size());
        assertEquals(snapshot.indexed, DirectGlCaptureFunctionTable.ids().size());
    }

    @Test
    void distinctNamesStillIndexEveryRow() throws Exception {
        Snapshot snapshot = Snapshot.take();
        try {
            snapshot.clearForRegistration();
            DirectGlCaptureFunctionTable.register("glFirstSentinel", (byte) 0, 1);
            DirectGlCaptureFunctionTable.register("glSecondSentinel", (byte) 0, 2);
            DirectGlCaptureFunctionTable.register("glThirdSentinel", (byte) 0, 3);

            DirectGlCaptureFunctionTable.finishRegistration();

            assertEquals(3, DirectGlCaptureFunctionTable.table().size());
            assertEquals(Integer.valueOf(0),
                    DirectGlCaptureFunctionTable.ids().get("glFirstSentinel"));
            assertEquals(Integer.valueOf(1),
                    DirectGlCaptureFunctionTable.ids().get("glSecondSentinel"));
            assertEquals(Integer.valueOf(2),
                    DirectGlCaptureFunctionTable.ids().get("glThirdSentinel"));
            assertEquals("glSecondSentinel", DirectGlCaptureFunctionTable.row(1).name);
        } finally {
            snapshot.restore();
        }
        assertEquals(snapshot.rows, DirectGlCaptureFunctionTable.table().size());
        assertEquals(snapshot.indexed, DirectGlCaptureFunctionTable.ids().size());
    }

    /** The table's static state, copied out and put back exactly. */
    private static final class Snapshot {
        private final List<GlFn> table;
        private final Map<String, Integer> ids;
        private final boolean finished;
        private final int rows;
        private final int indexed;

        private Snapshot(List<GlFn> table, Map<String, Integer> ids, boolean finished) {
            this.table = table;
            this.ids = ids;
            this.finished = finished;
            this.rows = table.size();
            this.indexed = ids.size();
        }

        static Snapshot take() throws Exception {
            return new Snapshot(new ArrayList<>(liveTable()), new HashMap<>(liveIds()),
                    finishedField().getBoolean(null));
        }

        void clearForRegistration() throws Exception {
            liveTable().clear();
            liveIds().clear();
            finishedField().setBoolean(null, false);
        }

        void restore() throws Exception {
            liveTable().clear();
            liveTable().addAll(table);
            liveIds().clear();
            liveIds().putAll(ids);
            finishedField().setBoolean(null, finished);
        }

        @SuppressWarnings("unchecked")
        private static List<GlFn> liveTable() throws Exception {
            Field field = DirectGlCaptureFunctionTable.class.getDeclaredField("TABLE");
            field.setAccessible(true);
            return (List<GlFn>) field.get(null);
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Integer> liveIds() throws Exception {
            Field field = DirectGlCaptureFunctionTable.class.getDeclaredField("IDS");
            field.setAccessible(true);
            return (Map<String, Integer>) field.get(null);
        }

        private static Field finishedField() throws Exception {
            Field field = DirectGlCaptureFunctionTable.class
                    .getDeclaredField("registrationFinished");
            field.setAccessible(true);
            return field;
        }
    }
}
