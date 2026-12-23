/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A descriptor set bound in a fullscreen recording that can still be submitted must not be
 * written ({@code VUID-vkQueueSubmit-pCommandBuffers-00070}).
 */
class PackUpsampleSetLedgerTest {

    private final PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(2);

    private int acquire(int slot, long epochAtFrameHead, long epoch, long view) {
        return ledger.acquire(slot, epochAtFrameHead, epoch, view, 2, 3, 4, 5);
    }

    @Test
    void theSameViewsKeepTheirSetWithoutAWrite() {
        int set = acquire(0, 1, 1, 10);
        assertTrue(ledger.needsWrite());
        assertEquals(set, acquire(0, 1, 1, 10));
        assertFalse(ledger.needsWrite());
    }

    @Test
    void setsStayUntouchedForTheWholeEpochHoweverManyAreNeeded() {
        // More than the 32 sets the upsampler used to wrap around at.
        int needed = 100;
        for (int view = 0; view < needed; view++) {
            assertEquals(view, acquire(0, 1, 1, 1000 + view));
            assertTrue(ledger.needsWrite());
        }
        for (int view = 0; view < needed; view++) {
            assertEquals(view, acquire(0, 1, 1, 1000 + view));
            assertFalse(ledger.needsWrite(), "Set " + view + " was handed to other views.");
        }
    }

    @Test
    void everyViewIsPartOfTheKey() {
        int set = ledger.acquire(0, 1, 1, 1, 2, 3, 4, 5);
        assertNotEquals(set, ledger.acquire(0, 1, 1, 9, 2, 3, 4, 5));
        assertNotEquals(set, ledger.acquire(0, 1, 1, 1, 9, 3, 4, 5));
        assertNotEquals(set, ledger.acquire(0, 1, 1, 1, 2, 9, 4, 5));
        assertNotEquals(set, ledger.acquire(0, 1, 1, 1, 2, 3, 9, 5));
        assertNotEquals(set, ledger.acquire(0, 1, 1, 1, 2, 3, 4, 9));
    }

    @Test
    void anEpochThatEndsMidFrameDoesNotReleaseTheSetsOfThatFrame() {
        int before = acquire(0, 1, 1, 10);
        int after = acquire(0, 1, 2, 10);
        assertNotEquals(before, after, "The frame being recorded may already bind the first set.");
        assertTrue(ledger.needsWrite(), "A view handle of an ended epoch may name another image.");
    }

    @Test
    void setsOfEndedEpochsAreReusedSoTheSlotStopsGrowing() {
        int highest = 0;
        for (long epoch = 1; epoch < 200; epoch++) {
            highest = Math.max(highest, acquire(0, epoch - 1, epoch, 10));
            highest = Math.max(highest, acquire(0, epoch - 1, epoch, 11));
        }
        assertTrue(highest < 4, "An epoch that ends every frame needs two frames of sets, got index "
                + highest + ".");
    }

    @Test
    void slotsDoNotShareSets() {
        assertEquals(0, acquire(0, 1, 1, 10));
        assertEquals(0, acquire(1, 1, 1, 10));
        assertTrue(ledger.needsWrite(), "The same index is a different set in another slot.");
    }
}
