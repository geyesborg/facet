package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

final class StateSetFrozenMembersContractTest {

    @Test
    void producerArrayCannotMoveTheSetAfterConstruction() {
        long[] handedIn = {(1L << 3) | (1L << 6)};
        StateSet set = new StateSet(0, handedIn, 0, 0, false);
        handedIn[0] = 0L;
        assertTrue(set.contains(3));
        assertTrue(set.contains(6));
        assertFalse(set.contains(4));
    }

    @Test
    void handedOutTableIsACopyAndTheFieldIsNotPublic() throws Exception {
        assertFalse(Modifier.isPublic(
                StateSet.class.getDeclaredField("members").getModifiers()));
        StateSet set = new StateSet(0, new long[] {1L << 3}, 0, 0, false);
        long[] handedOut = set.members();
        Arrays.fill(handedOut, 0L);
        assertTrue(set.contains(3));
        assertArrayEquals(new long[] {1L << 3}, set.members());
        assertNotSame(handedOut, set.members());
    }

    @Test
    void cachedMaskSetKeepsItsTableAndNullMembersAreRefused() {
        StateSet depth = StateSet.forMask(GL11.GL_DEPTH_BUFFER_BIT);
        long[] snapshot = depth.members().clone();
        Arrays.fill(depth.members(), 0L);
        assertArrayEquals(snapshot, depth.members());
        assertThrows(NullPointerException.class,
                () -> new StateSet(0, null, 0, 0, false));
    }
}
