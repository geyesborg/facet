package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A replay is attributed to the list that is executing - including while that list calls another list
 * on the way (0.3 harvest S5-T01, the nested-replay half).
 * <p>
 * The failure this pins: a replay that records its position under a single "last called list" slot is
 * overwritten by a nested {@code glCallList}, so the outer list's remaining commands are attributed to
 * the inner list for the rest of the replay - the attribution the quad capture reads when it decides
 * whose geometry a list holds. The current manager keeps the executing list in
 * {@link DisplayListManager#getCurrentRenderingList()} and restores the caller's value around a nested
 * execution; these probes read that value from inside the replay itself.
 */
class DisplayListNestedReplayAttributionTest {

    private static final int GL_COMPILE = 0x1300;

    // Ids no other test in this module compiles, so the shared static cache cannot collide.
    private static final int OUTER = 780201;
    private static final int INNER = 780202;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(OUTER, 1);
        DisplayListManager.glDeleteLists(INNER, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void anOuterListsReplayIsFiledUnderItsOwnName() {
        List<Integer> seenInsideInner = new ArrayList<>();
        List<Integer> seenAfterNestedCall = new ArrayList<>();

        DisplayListManager.glNewList(INNER, GL_COMPILE);
        DisplayListManager.recordComplexCommand(
                () -> seenInsideInner.add(DisplayListManager.getCurrentRenderingList()));
        DisplayListManager.glEndList();

        DisplayListManager.glNewList(OUTER, GL_COMPILE);
        DisplayListManager.glCallList(INNER);
        DisplayListManager.recordComplexCommand(
                () -> seenAfterNestedCall.add(DisplayListManager.getCurrentRenderingList()));
        DisplayListManager.glEndList();

        DisplayListManager.glCallList(OUTER);

        assertEquals(List.of(INNER), seenInsideInner,
                "while the inner list executes, the executing list is the inner one");
        assertEquals(List.of(OUTER), seenAfterNestedCall,
                "when the nested call returns, the outer list's own name is restored - "
                        + "its remaining commands are not filed under the inner list");
        assertEquals(-1, DisplayListManager.getCurrentRenderingList(),
                "no list is executing once the replay completes");
    }
}
