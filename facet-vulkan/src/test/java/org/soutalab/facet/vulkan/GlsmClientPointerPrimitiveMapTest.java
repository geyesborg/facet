package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The client-array pointer records ({@link GlsmClientArrayState#clientPointer(int, boolean)} and
 * {@link GlsmClientArrayState#setClientPointer}) are keyed by the array enum. Those enums
 * (GL_VERTEX_ARRAY 0x8074 and its neighbours) lie outside the Integer cache, so the records are
 * held in a primitive int map; these tests execute the real owner and check the get-or-create
 * semantics on both sides of the cache boundary, and that the lookup path does not allocate.
 * <p>
 * The owner is a process-wide singleton with no remove for pointer records, so the tests only use
 * keys no production caller touches (GL_INDEX_ARRAY 0x8077, GL_EDGE_FLAG_ARRAY 0x8079, and
 * synthetic values); records they leave behind are never read by anything else.
 */
class GlsmClientPointerPrimitiveMapTest {
    private static final int GL_INDEX_ARRAY = 0x8077;
    private static final int GL_EDGE_FLAG_ARRAY = 0x8079;
    private static final int GL_FLOAT = 0x1406;

    @Test
    void anAbsentRecordIsNullAndALookupWithoutCreateDoesNotCreateIt() {
        GlsmClientArrayState owner = GlsmClientArrayState.current();
        int key = 0x7A11_0001;
        assertNull(owner.clientPointer(key, false));
        assertNull(owner.clientPointer(key, false), "a create=false lookup must not file a record");
    }

    @Test
    void getOrCreateHandsBackOneLiveRecordPerKeyAcrossTheIntegerCacheBoundary() {
        GlsmClientArrayState owner = GlsmClientArrayState.current();
        // Values just inside and just outside Integer's cache, both signs, plus the extremes.
        int[] keys = {0x7A12_0000 + 127, 0x7A12_0000 + 128, -0x7A12_0080, -0x7A12_0081,
                Integer.MAX_VALUE - 7, Integer.MIN_VALUE + 7, GL_EDGE_FLAG_ARRAY};
        GlsmClientArrayState.Pointer[] filed = new GlsmClientArrayState.Pointer[keys.length];
        for (int i = 0; i < keys.length; i++) {
            filed[i] = owner.clientPointer(keys[i], true);
            assertNotNull(filed[i]);
        }
        for (int i = 0; i < keys.length; i++) {
            // A key computed at run time (a distinct Integer identity under the old boxed map)
            // must still find the same record.
            int sameValue = Integer.parseInt(Integer.toString(keys[i]));
            assertSame(filed[i], owner.clientPointer(sameValue, true), "create on an existing key returns it");
            assertSame(filed[i], owner.clientPointer(sameValue, false));
            for (int j = 0; j < i; j++) {
                assertNotSame(filed[j], filed[i], "each array enum has its own record");
            }
        }
    }

    @Test
    void aFreshRecordStartsZeroedAndSetClientPointerFilesTheWholeTuple() {
        GlsmClientArrayState owner = GlsmClientArrayState.current();
        GlsmClientArrayState.Pointer fresh = owner.clientPointer(0x7A13_0001, true);
        assertEquals(0, fresh.size);
        assertEquals(0, fresh.type);
        assertEquals(0, fresh.stride);
        assertEquals(0L, fresh.offset);
        assertEquals(0, fresh.buffer);
        assertFalse(fresh.enabled);
        assertFalse(fresh.normalized);
        assertFalse(fresh.integer);

        long version = owner.version();
        owner.setClientPointer(GL_INDEX_ARRAY, 3, GL_FLOAT, 28, 0x1_0000_0010L, 4242);
        assertTrue(owner.version() > version, "a pointer write bumps the owner version");
        GlsmClientArrayState.Pointer record = owner.clientPointer(GL_INDEX_ARRAY, false);
        assertNotNull(record, "setClientPointer files the record");
        assertEquals(3, record.size);
        assertEquals(GL_FLOAT, record.type);
        assertEquals(28, record.stride);
        assertEquals(0x1_0000_0010L, record.offset);
        assertEquals(4242, record.buffer);

        owner.setClientPointer(GL_INDEX_ARRAY, 2, GL_FLOAT, 8, 64L, 7);
        assertSame(record, owner.clientPointer(GL_INDEX_ARRAY, false), "a re-set rewrites the same record");
        assertEquals(2, record.size);
        assertEquals(8, record.stride);
        assertEquals(64L, record.offset);
        assertEquals(7, record.buffer);
    }

    @Test
    void theLookupAndWritePathsDoNotAllocatePerCall() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        GlsmClientArrayState owner = GlsmClientArrayState.current();
        owner.setClientPointer(GL_EDGE_FLAG_ARRAY, 1, GL_FLOAT, 4, 0L, 0);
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
        assertEquals((long) rounds * 4 * 2, sum, "every lookup answered the filed record, every round");
        assertTrue(allocated < 64 * 1024,
                "client-pointer path allocated " + allocated + " bytes over " + rounds + " rounds");
    }

    /** One draw's worth of pointer traffic: a gl*Pointer write plus the reads a push/pop does. */
    private static long round(GlsmClientArrayState owner, int i) {
        owner.setClientPointer(GL_EDGE_FLAG_ARRAY, 1, GL_FLOAT, 4, i, 0);
        return owner.clientPointer(GL_EDGE_FLAG_ARRAY, true).stride
                + owner.clientPointer(GL_EDGE_FLAG_ARRAY, false).stride;
    }
}
