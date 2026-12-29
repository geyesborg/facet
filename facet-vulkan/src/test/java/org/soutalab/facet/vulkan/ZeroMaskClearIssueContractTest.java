package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A clear naming no buffer latches nothing. The capture route issues the
 * effective mask, which is 0 for a plain {@code glClear(0)} and for a clear
 * whose every named buffer is write-masked off; that call must not rewrite
 * the pending clear's framebuffer/isMain context, count a main or foreign
 * clear, or bump the version. Counts and version are asserted relative to
 * their values at test entry because the latch is the process-wide current
 * instance, as in the neighbouring clear tests; the pending mask is consumed
 * around every test.
 */
class ZeroMaskClearIssueContractTest {

    private static final int COLOUR = 0x4000;
    private static final int DEPTH = 0x0100;

    private final FramebufferClearState clears = FramebufferClearState.current();

    @BeforeEach
    @AfterEach
    void nothingPending() {
        this.clears.consumePending();
    }

    @Test
    void aZeroMaskIssueOnAnEmptyLatchMovesNothing() {
        boolean pendingIsMain = this.clears.pendingIsMain();
        int mainClears = this.clears.mainClears();
        int foreignClears = this.clears.foreignClears();
        long version = this.clears.version();

        this.clears.issue(0, 99, false);
        this.clears.issue(0, 15, true);

        assertFalse(this.clears.hasPending(), "a zero-mask clear leaves nothing pending");
        assertEquals(0, this.clears.pendingMask());
        assertEquals(-1, this.clears.pendingDrawFbo());
        assertEquals(pendingIsMain, this.clears.pendingIsMain());
        assertEquals(mainClears, this.clears.mainClears(), "no main clear was issued");
        assertEquals(foreignClears, this.clears.foreignClears(), "no foreign clear was issued");
        assertEquals(version, this.clears.version());
    }

    @Test
    void aZeroMaskIssueDoesNotRewriteAPendingMainClear() {
        this.clears.issue(COLOUR, 15, true);
        int mainClears = this.clears.mainClears();
        int foreignClears = this.clears.foreignClears();
        long version = this.clears.version();
        int channelMask = this.clears.pendingChannelMask();

        this.clears.issue(0, 3, false);

        assertEquals(COLOUR, this.clears.pendingMask(), "the latched colour clear is still owed");
        assertEquals(15, this.clears.pendingDrawFbo(),
                "still attributed to the framebuffer it was issued against");
        assertTrue(this.clears.pendingBelongsToMain(),
                "a zero-mask foreign call does not re-attribute it");
        assertEquals(channelMask, this.clears.pendingChannelMask());
        assertEquals(mainClears, this.clears.mainClears());
        assertEquals(foreignClears, this.clears.foreignClears());
        assertEquals(version, this.clears.version());
    }

    @Test
    void aZeroMaskIssueDoesNotRewriteAPendingForeignClear() {
        this.clears.issue(DEPTH, 3, false);
        int mainClears = this.clears.mainClears();
        int foreignClears = this.clears.foreignClears();
        long version = this.clears.version();

        this.clears.issue(0, 15, true);

        assertEquals(DEPTH, this.clears.pendingMask(), "the latched depth clear is still owed");
        assertEquals(3, this.clears.pendingDrawFbo());
        assertFalse(this.clears.pendingBelongsToMain(),
                "a zero-mask main call does not claim another framebuffer's clear");
        assertEquals(mainClears, this.clears.mainClears());
        assertEquals(foreignClears, this.clears.foreignClears());
        assertEquals(version, this.clears.version());
    }
}
