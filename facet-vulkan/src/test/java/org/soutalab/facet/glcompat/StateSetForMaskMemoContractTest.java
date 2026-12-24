package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

final class StateSetForMaskMemoContractTest {

    @Test
    void repeatedMaskReturnsTheSameInstance() {
        StateSet first = StateSet.forMask(GL11.GL_ENABLE_BIT);
        for (int i = 0; i < 8; i++) {
            assertSame(first, StateSet.forMask(GL11.GL_ENABLE_BIT));
        }
        assertEquals(GL11.GL_ENABLE_BIT, first.glMask);
        assertTrue(first.blendSnapshot);
    }

    @Test
    void alternatingMasksKeepTheirOwnInstancesAndFields() {
        StateSet depth = StateSet.forMask(GL11.GL_DEPTH_BUFFER_BIT);
        StateSet color = StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT);
        assertNotSame(depth, color);
        for (int i = 0; i < 8; i++) {
            assertSame(depth, StateSet.forMask(GL11.GL_DEPTH_BUFFER_BIT));
            assertSame(color, StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT));
        }
        assertEquals(GL11.GL_DEPTH_BUFFER_BIT, depth.glMask);
        assertEquals(StateSet.R_DEPTH, depth.restore);
        assertFalse(depth.blendSnapshot);
        assertEquals(GL11.GL_COLOR_BUFFER_BIT, color.glMask);
        assertEquals(StateSet.R_BLEND | StateSet.R_COLOR_MASK | StateSet.R_CLEAR_COLOR
            | StateSet.R_DRAW_BUFFER | StateSet.R_LOGIC_OP, color.restore);
        assertEquals(StateSet.B_FRAG_COLORBUF, color.bump);
        assertTrue(color.blendSnapshot);
    }

    @Test
    void zeroAndCombinedMasksResolveExactly() {
        StateSet none = StateSet.forMask(0);
        assertSame(none, StateSet.forMask(0));
        assertEquals(0, none.glMask);
        assertEquals(0, none.restore);
        assertEquals(0, none.bump);
        assertFalse(none.blendSnapshot);

        int combined = GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_SCISSOR_BIT;
        StateSet both = StateSet.forMask(combined);
        assertSame(both, StateSet.forMask(combined));
        assertEquals(combined, both.glMask);
        assertEquals(StateSet.R_DEPTH | StateSet.R_SCISSOR, both.restore);
        assertNotSame(none, both);
        assertSame(none, StateSet.forMask(0));
    }
}
