package org.soutalab.facet.core.frame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the C-3 store contract: the geometry-source predicate is true only where a
 * producer actually recorded quads, declines are recorded but never claim geometry, and
 * the staleness check that drives section remeshes fires once per signature change.
 */
class BakedGeometryStoreTest {

    private static final String CHEST = "TileEntityChestRenderer";

    @Test
    void unvisitedBlockEntityHasNoGeometry() {
        BakedGeometryStore store = new BakedGeometryStore();
        assertFalse(store.hasBakedGeometry(1, 64, -3, CHEST));
    }

    @Test
    void bakedEntryClaimsGeometry() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(1, 64, -3, CHEST, 18, "chest|f=0");
        assertTrue(store.hasBakedGeometry(1, 64, -3, CHEST));
        assertEquals(18, store.entry(1, 64, -3, CHEST).quadCount());
    }

    @Test
    void declineEntryClaimsNoGeometryButRecordsTheVisit() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putDecline(1, 64, -3, CHEST, "chest|animating");
        assertFalse(store.hasBakedGeometry(1, 64, -3, CHEST));
        assertEquals("chest|animating", store.entry(1, 64, -3, CHEST).signature());
    }

    @Test
    void putBakedRejectsNonPositiveCounts() {
        BakedGeometryStore store = new BakedGeometryStore();
        assertThrows(IllegalArgumentException.class,
                () -> store.putBaked(0, 0, 0, CHEST, 0, "sig"));
    }

    @Test
    void kindsAndPositionsAreIndependent() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(1, 64, -3, CHEST, 18, "a");
        assertFalse(store.hasBakedGeometry(1, 64, -3, "TileEntityBedRenderer"));
        assertFalse(store.hasBakedGeometry(2, 64, -3, CHEST));
        assertFalse(store.hasBakedGeometry(1, 65, -3, CHEST));
        assertFalse(store.hasBakedGeometry(1, 64, -4, CHEST));
    }

    @Test
    void negativeCoordinatesRoundTrip() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(-17, 5, -1, CHEST, 6, "a");
        assertTrue(store.hasBakedGeometry(-17, 5, -1, CHEST));
        assertFalse(store.hasBakedGeometry(-16, 5, -1, CHEST));
        assertFalse(store.hasBakedGeometry(-17, 5, 0, CHEST));
    }

    @Test
    void staleFiresOncePerSignatureChange() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(4, 64, 4, CHEST, 18, "closed");
        assertFalse(store.noteStale(4, 64, 4, CHEST, "closed"));
        assertTrue(store.noteStale(4, 64, 4, CHEST, "animating"));
        assertFalse(store.noteStale(4, 64, 4, CHEST, "animating"));
        // The producer's rewrite under the new signature re-arms the check.
        store.putDecline(4, 64, 4, CHEST, "animating");
        assertFalse(store.noteStale(4, 64, 4, CHEST, "animating"));
        assertTrue(store.noteStale(4, 64, 4, CHEST, "closed"));
    }

    @Test
    void absentEntryRequestsOneRemeshPerSignature() {
        BakedGeometryStore store = new BakedGeometryStore();
        assertTrue(store.noteStale(9, 70, 9, CHEST, "closed"));
        assertFalse(store.noteStale(9, 70, 9, CHEST, "closed"));
        store.putBaked(9, 70, 9, CHEST, 18, "closed");
        assertFalse(store.noteStale(9, 70, 9, CHEST, "closed"));
    }

    @Test
    void clearSectionDropsOnlyThatSection() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(3, 65, 3, CHEST, 18, "a");        // section (0, 4, 0)
        store.putBaked(19, 65, 3, CHEST, 18, "a");       // section (1, 4, 0)
        store.putBaked(-3, 65, 3, CHEST, 18, "a");       // section (-1, 4, 0)
        store.clearSection(0, 4, 0);
        assertFalse(store.hasBakedGeometry(3, 65, 3, CHEST));
        assertTrue(store.hasBakedGeometry(19, 65, 3, CHEST));
        assertTrue(store.hasBakedGeometry(-3, 65, 3, CHEST));
        assertEquals(2, store.size());
    }
}
