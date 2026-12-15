package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Every scalar {@link GlsmEnableState#set(int, boolean)} (each glEnable, glDisable,
 * glEnableClientState, glDisableClientState and glDepthMask routed through the capture entry)
 * drops the per-index exceptions glEnablei/glDisablei recorded for that capability. The exception
 * records are boxed-key maps, and capability enums lie outside the Integer cache, so set() skips
 * the probes while no capability holds an exception. These tests execute the real owner and check
 * that the GL indexed-enable semantics and the version bumps the replay key folds in are unchanged
 * on both sides of the Integer cache (capability and index), with and without exceptions recorded
 * elsewhere, and that the scalar path does not allocate per call when no exception is recorded.
 * <p>
 * The owner is a process-wide singleton. The tests only use capability values no production caller
 * touches (0x007F, 0x0080 and the 0xFF00 block, all inside the 0x10000 flat range), and every test
 * ends with a scalar set() on each of them, which drops the exceptions it recorded.
 */
class GlsmEnableStateScalarSetTest {
    private static final int CAP_IN_CACHE = 0x007F;
    private static final int CAP_PAST_CACHE = 0x0080;
    private static final int CAP_A = 0xFF01;
    private static final int CAP_B = 0xFF02;
    private static final int CAP_ALLOC = 0xFF10;
    private static final int[] ALL_CAPS = {CAP_IN_CACHE, CAP_PAST_CACHE, CAP_A, CAP_B, CAP_ALLOC};

    /** A value equal to {@code v} but computed at run time (a distinct Integer identity under a boxed map). */
    private static int fresh(int v) {
        return Integer.parseInt(Integer.toString(v));
    }

    @AfterEach
    void dropRecordedExceptions() {
        for (int cap : ALL_CAPS) {
            GlsmEnableState.current().set(cap, false);
        }
    }

    @Test
    void perIndexExceptionsOverrideTheBroadcastOnBothSidesOfTheIntegerCache() {
        GlsmEnableState owner = GlsmEnableState.current();
        int[] caps = {CAP_IN_CACHE, CAP_PAST_CACHE, CAP_A};
        int[] indices = {1, 127, 128, 1000, Integer.MAX_VALUE};
        for (int cap : caps) {
            owner.set(cap, true);
            for (int index : indices) {
                assertTrue(owner.enabledIndexed(fresh(cap), fresh(index)), "broadcast enable reaches every index");
            }
            for (int index : indices) {
                owner.setIndexed(cap, index, false);
            }
            for (int index : indices) {
                assertFalse(owner.enabledIndexed(fresh(cap), fresh(index)),
                        "cap 0x" + Integer.toHexString(cap) + " index " + index + " exception wins over broadcast");
            }
            assertTrue(owner.enabledIndexed(cap, 2), "an index without an exception keeps the broadcast");
            assertTrue(owner.enabledIndexed(cap, 129), "an index without an exception keeps the broadcast");
            assertTrue(owner.enabled(cap), "a non-zero indexed disable leaves the scalar seat alone");

            owner.setIndexed(cap, 128, true);
            assertTrue(owner.enabledIndexed(cap, fresh(128)), "re-enabling an index moves it out of the disabled set");
            assertFalse(owner.enabledIndexed(cap, fresh(127)));
        }
    }

    @Test
    void aScalarSetBroadcastsAndDropsEveryRecordedException() {
        GlsmEnableState owner = GlsmEnableState.current();
        owner.set(CAP_B, false);
        owner.setIndexed(CAP_B, 300, true);
        owner.setIndexed(CAP_B, 5, true);
        assertTrue(owner.enabledIndexed(CAP_B, fresh(300)));
        assertFalse(owner.enabledIndexed(CAP_B, 301));

        long version = owner.version();
        owner.set(fresh(CAP_B), false);
        assertTrue(owner.version() > version, "dropping recorded exceptions bumps the version");
        assertFalse(owner.enabledIndexed(CAP_B, 300), "the scalar disable dropped the per-index enable");
        assertFalse(owner.enabledIndexed(CAP_B, 5));

        version = owner.version();
        owner.set(CAP_B, false);
        assertEquals(version, owner.version(), "an unchanged scalar set with no exceptions leaves the version");

        owner.set(CAP_B, true);
        assertTrue(owner.enabledIndexed(CAP_B, 300), "the broadcast now answers for every index");
    }

    @Test
    void aScalarSetOnOneCapabilityLeavesAnotherCapabilitysExceptions() {
        GlsmEnableState owner = GlsmEnableState.current();
        owner.set(CAP_A, false);
        owner.set(CAP_B, false);
        owner.setIndexed(CAP_A, 200, true);

        long version = owner.version();
        owner.set(CAP_B, false);
        assertEquals(version, owner.version(), "CAP_B had no exceptions and its value did not change");
        owner.set(CAP_PAST_CACHE, true);
        owner.set(CAP_PAST_CACHE, false);
        assertTrue(owner.enabledIndexed(CAP_A, fresh(200)), "CAP_A's exception survives other capabilities' sets");
        assertFalse(owner.enabledIndexed(CAP_A, 201));

        // Once the last exception is dropped, set() keeps the same answers on the empty fast path.
        owner.set(CAP_A, false);
        assertFalse(owner.enabledIndexed(CAP_A, 200));
        version = owner.version();
        owner.set(CAP_A, true);
        assertTrue(owner.version() > version, "a changed scalar value still bumps the version");
        assertTrue(owner.enabled(CAP_A));
        assertTrue(owner.enabledIndexed(CAP_A, 200), "the broadcast reaches every index");
        assertTrue(owner.observed(CAP_A));
    }

    @Test
    void indexedWritesBumpTheVersionOnlyOnChangeAndIndexZeroMovesTheScalarSeat() {
        GlsmEnableState owner = GlsmEnableState.current();
        owner.set(CAP_A, false);
        long version = owner.version();
        owner.setIndexed(CAP_A, 200, true);
        long afterFirst = owner.version();
        assertTrue(afterFirst > version, "a new exception bumps the version");
        owner.setIndexed(CAP_A, fresh(200), true);
        assertEquals(afterFirst, owner.version(), "a repeated identical indexed write is not a change");
        owner.setIndexed(CAP_A, 200, false);
        assertTrue(owner.version() > afterFirst, "flipping an exception bumps the version");
        assertFalse(owner.enabledIndexed(CAP_A, 200));

        assertFalse(owner.enabled(CAP_A));
        owner.setIndexed(CAP_A, 0, true);
        assertTrue(owner.enabled(CAP_A), "index 0 is the scalar seat");
        assertTrue(owner.enabledIndexed(CAP_A, 0));
        assertTrue(owner.observed(CAP_A));
    }

    @Test
    void outOfRangeArgumentsAreIgnored() {
        GlsmEnableState owner = GlsmEnableState.current();
        long version = owner.version();
        owner.set(-1, true);
        owner.set(0x10000, true);
        owner.setIndexed(-1, 3, true);
        owner.setIndexed(0x10000, 3, true);
        owner.setIndexed(CAP_A, -1, true);
        assertEquals(version, owner.version());
        assertFalse(owner.enabledIndexed(-1, 3));
        assertFalse(owner.enabledIndexed(0x10000, 3));
        assertFalse(owner.enabledIndexed(CAP_A, -1));
    }

    @Test
    void theScalarSetPathDoesNotAllocatePerCallWithNoExceptionRecorded() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        GlsmEnableState owner = GlsmEnableState.current();
        int rounds = 100_000;
        long sum = 0;
        for (int i = 0; i < rounds; i++) {
            sum += round(owner, i);
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        sum = 0;
        for (int i = 0; i < rounds; i++) {
            sum += round(owner, i);
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;
        assertEquals(rounds, sum, "every round read back the enable it wrote");
        assertTrue(allocated < 64 * 1024,
                "scalar enable path allocated " + allocated + " bytes over " + rounds + " rounds");
    }

    /** One draw's worth of capability traffic: enable/disable writes plus the read a query does. */
    private static long round(GlsmEnableState owner, int i) {
        boolean on = (i & 1) == 0;
        owner.set(CAP_ALLOC, on);
        owner.set(CAP_ALLOC, !on);
        owner.set(CAP_ALLOC, on);
        return owner.enabled(CAP_ALLOC) == on ? 1 : 0;
    }
}
