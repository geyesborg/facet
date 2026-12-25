package org.soutalab.facet.core.frame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A null kind or signature used to be stored as-is: the freshness check
 * dereferences the stored signature on every call, so one bad write threw
 * per frame instead of failing at the write, and a null-kind staleness ask
 * filed an absent-request under a key no real kind can match or clear.
 * Null writes and asks are refused before either map changes, like the
 * existing non-positive quad-count check.
 */
class BakedGeometryStoreNullContractTest {

    private static final String CHEST = "TileEntityChestRenderer";

    @Test
    void nullWritesAreRefusedAndLeaveTheStoredEntryIntact() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(1, 64, -3, CHEST, 18, "chest|closed");

        assertThrows(NullPointerException.class,
                () -> store.putBaked(1, 64, -3, null, 18, "chest|closed"));
        assertThrows(NullPointerException.class,
                () -> store.putBaked(1, 64, -3, CHEST, 18, null));
        assertThrows(NullPointerException.class,
                () -> store.putDecline(1, 64, -3, null, "chest|animating"));
        assertThrows(NullPointerException.class,
                () -> store.putDecline(1, 64, -3, CHEST, null));

        assertTrue(store.hasBakedGeometry(1, 64, -3, CHEST));
        assertEquals("chest|closed", store.entry(1, 64, -3, CHEST).signature());
        assertFalse(store.noteStale(1, 64, -3, CHEST, "chest|closed"));
    }

    @Test
    void refusedWriteDoesNotClearTheAbsentRequest() {
        BakedGeometryStore store = new BakedGeometryStore();
        assertTrue(store.noteStale(9, 70, 9, CHEST, "chest|closed"));

        assertThrows(NullPointerException.class,
                () -> store.putDecline(9, 70, 9, CHEST, null));

        assertNull(store.entry(9, 70, 9, CHEST));
        assertFalse(store.noteStale(9, 70, 9, CHEST, "chest|closed"));
    }

    @Test
    void nullStalenessAsksAreRefusedWithoutRecording() {
        BakedGeometryStore store = new BakedGeometryStore();

        assertThrows(NullPointerException.class,
                () -> store.noteStale(9, 70, 9, null, "chest|closed"));
        assertThrows(NullPointerException.class,
                () -> store.noteStale(9, 70, 9, CHEST, null));

        // Neither refused ask consumed the one remesh request per signature.
        assertTrue(store.noteStale(9, 70, 9, CHEST, "chest|closed"));
        assertFalse(store.noteStale(9, 70, 9, CHEST, "chest|closed"));
    }
}
