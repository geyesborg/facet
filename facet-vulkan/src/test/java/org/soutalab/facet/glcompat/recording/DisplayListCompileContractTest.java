package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLStateManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which GL commands a display list executes instead of compiling (0.3 harvest S5-T01, in the current
 * manager's vocabulary).
 * <p>
 * {@code glNewList(name, GL_COMPILE)} must not defer the commands §5.4 of the OpenGL spec excludes:
 * a {@code glGetIntegerv} issued between NewList and EndList whose answer is deferred reads its output
 * array uninitialised, and a deferred {@code glDeleteLists} would retire a name that may already have
 * been reissued (the #393 failure shape). The current manager routes the excluded set straight through:
 * name allocation answers from the allocator at once, deletion removes from the cache at once, and a
 * query answers from live state at once - while drawing state is recorded and <em>not</em> executed.
 */
class DisplayListCompileContractTest {

    private static final int GL_COMPILE = 0x1300;

    // Ids no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_STATE = 780101;
    private static final int LIST_VICTIM = 780102;
    private static final int LIST_WITNESS = 780103;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_STATE, 1);
        DisplayListManager.glDeleteLists(LIST_VICTIM, 1);
        DisplayListManager.glDeleteLists(LIST_WITNESS, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void drawingStateIsCompiledNotExecutedAndQueriesAnswerAtOnce() {
        assertFalse(GLStateManager.glIsEnabled(GL11.GL_BLEND), "premise: blend starts off");
        DisplayListManager.glNewList(LIST_STATE, GL_COMPILE);
        try {
            GLStateManager.glEnable(GL11.GL_BLEND);
            assertEquals(1, DisplayListManager.getCommandCount(), "the enable was recorded");
            assertFalse(GLStateManager.glIsEnabled(GL11.GL_BLEND),
                    "under GL_COMPILE the enable is the list's meaning, not live state: "
                            + "the query answers the value in force now, immediately");
        } finally {
            DisplayListManager.glEndList();
        }
        CompiledDisplayList compiled = DisplayListManager.getDisplayList(LIST_STATE);
        assertNotNull(compiled);
        assertEquals(1, compiled.getCommandCounts().get(GLCommand.ENABLE),
                "the compiled list holds exactly the recorded enable");
        assertFalse(GLStateManager.glIsEnabled(GL11.GL_BLEND),
                "compiling never executed it either");
    }

    @Test
    void nameAllocationExecutesImmediately() {
        DisplayListManager.glNewList(LIST_STATE, GL_COMPILE);
        int base = -1;
        try {
            base = GLStateManager.glGenLists(4);
            assertTrue(base > 0, "glGenLists returns a name to the caller that asked for it, now");
            int second = GLStateManager.glGenLists(4);
            assertTrue(second > 0 && (second >= base + 4 || second + 4 <= base),
                    "the first range was really allocated, not deferred into the list: "
                            + "a second allocation answers at once with a disjoint range "
                            + "(adjacency is not part of the contract - the shared allocator "
                            + "may hold reserved names, e.g. the list being compiled, in between)");
        } finally {
            DisplayListManager.glEndList();
            GLStateManager.glDeleteLists(base, 8);
        }
        assertSame(CompiledDisplayList.EMPTY, DisplayListManager.getDisplayList(LIST_STATE),
                "allocation left no command in the list being compiled");
    }

    @Test
    void deletionExecutesImmediatelyEvenMidCompile() {
        DisplayListManager.glNewList(LIST_VICTIM, GL_COMPILE);
        DisplayListManager.recordColor(1.0f, 0.0f, 0.0f, 1.0f);
        DisplayListManager.glEndList();
        assertNotNull(DisplayListManager.getDisplayList(LIST_VICTIM), "premise: the victim is compiled");

        DisplayListManager.glNewList(LIST_WITNESS, GL_COMPILE);
        try {
            GLStateManager.glDeleteLists(LIST_VICTIM, 1);
            assertNull(DisplayListManager.getDisplayList(LIST_VICTIM),
                    "glDeleteLists retires the name now; replaying it later would retire "
                            + "a name that was reissued in the meantime");
        } finally {
            DisplayListManager.glEndList();
        }
    }
}
