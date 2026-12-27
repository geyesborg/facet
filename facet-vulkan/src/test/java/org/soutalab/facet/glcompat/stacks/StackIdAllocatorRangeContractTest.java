package org.soutalab.facet.glcompat.stacks;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Per-context stack ids and static stack ids share one table sized
 * {@code capacity()}: per-context ids run from 0, static ids from 4096.
 * The static side already refused to overrun its 16 slots; the
 * per-context side handed out ids past 4096, aliasing the static slots,
 * and a second {@code beginContext()} mid-context reset the counter so
 * later stacks duplicated ids earlier stacks already own.
 *
 * <p>The allocator is process-static, so each test saves and restores
 * its fields; a real context built before or after sees no change.
 */
class StackIdAllocatorRangeContractTest {

    private static int get(String name) throws Exception {
        Field field = StackIdAllocator.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static void set(String name, int value) throws Exception {
        Field field = StackIdAllocator.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(null, value);
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void withFreshAllocator(Body body) throws Exception {
        int next = get("next");
        int perContext = get("perContext");
        int staticNext = get("staticNext");
        try {
            set("next", -1);
            set("perContext", -1);
            set("staticNext", 0);
            body.run();
        } finally {
            set("next", next);
            set("perContext", perContext);
            set("staticNext", staticNext);
        }
    }

    @Test
    void perContextIdsRefuseToRunIntoTheStaticRange() throws Exception {
        withFreshAllocator(() -> {
            StackIdAllocator.beginContext();
            int last = -1;
            for (int i = 0; i < 4096; i++) {
                last = StackIdAllocator.nextId();
            }
            assertEquals(4095, last);
            assertThrows(IllegalStateException.class, StackIdAllocator::nextId);
            // The refused id was not consumed into the static range.
            assertEquals(4096, StackIdAllocator.nextStaticId());
        });
    }

    @Test
    void beginningAgainMidContextDoesNotDuplicateIds() throws Exception {
        withFreshAllocator(() -> {
            StackIdAllocator.beginContext();
            assertEquals(0, StackIdAllocator.nextId());
            assertEquals(1, StackIdAllocator.nextId());
            assertThrows(IllegalStateException.class, StackIdAllocator::beginContext);
            // The outer context keeps its counter.
            assertEquals(2, StackIdAllocator.nextId());
            StackIdAllocator.endContext();
            // A following context of the same size still agrees.
            StackIdAllocator.beginContext();
            assertEquals(0, StackIdAllocator.nextId());
            assertEquals(1, StackIdAllocator.nextId());
            assertEquals(2, StackIdAllocator.nextId());
            StackIdAllocator.endContext();
        });
    }

    @Test
    void endingWithoutBeginIsRefused() throws Exception {
        withFreshAllocator(() -> {
            assertThrows(IllegalStateException.class, StackIdAllocator::endContext);
            assertEquals(-1, StackIdAllocator.nextId());
        });
    }
}
