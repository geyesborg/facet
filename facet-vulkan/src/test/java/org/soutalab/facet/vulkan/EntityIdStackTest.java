package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The entity-id bracket stack of hunt L-E D-5, behaviourally: brackets nest
 * (a TESR inside the entity pass, a layer inside its entity), the innermost
 * open bracket is the capture's reading, an empty stack reads -1 - the vertex
 * repack's "no entity" value - and an unbalanced pop degrades to that same
 * reading instead of failing.
 */
class EntityIdStackTest {

    @Test
    void theStackNestsAndDefaultsToNone() {
        EntityIdStack stack = new EntityIdStack();
        assertEquals(-1, stack.current(), "an empty stack must read none");
        stack.push(5);
        assertEquals(5, stack.current());
        stack.push(7);
        assertEquals(7, stack.current(), "the innermost bracket wins");
        stack.pop();
        assertEquals(5, stack.current(), "a pop restores the outer bracket");
        stack.pop();
        assertEquals(-1, stack.current());
        stack.pop();
        assertEquals(-1, stack.current(), "an unbalanced pop leaves the none reading");
        assertEquals(0, stack.depth());
    }

    @Test
    void theStackGrowsPastItsInitialDepth() {
        EntityIdStack stack = new EntityIdStack();
        for (int i = 0; i < 40; i++) {
            stack.push(100 + i);
        }
        assertEquals(40, stack.depth());
        assertEquals(139, stack.current());
        for (int i = 39; i >= 0; i--) {
            assertEquals(100 + i, stack.current());
            stack.pop();
        }
        assertEquals(-1, stack.current());
    }
}
