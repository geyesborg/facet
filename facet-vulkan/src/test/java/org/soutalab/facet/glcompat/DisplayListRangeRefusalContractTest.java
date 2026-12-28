package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

/**
 * A negative display-list range records {@code GL_INVALID_VALUE} and moves
 * no name. {@code glGenLists} on the GLSM seat used to throw
 * {@code IllegalArgumentException} out of the allocator for a zero or
 * negative range, the capture generate route returned 0 silently, and
 * {@code glDeleteLists} with a negative range returned silently on every
 * route (the hint's delete route dropped it before the seat could answer).
 * GL defines a negative range as {@code GL_INVALID_VALUE} for both calls;
 * a range of zero generates/deletes nothing, returns 0 for
 * {@code glGenLists}, and records no error. Neither call is a display-list
 * command here (a valid call executes at once), so a refusal inside
 * {@code GL_COMPILE} errors at once and replay records nothing. Valid
 * ranges still allocate contiguous names and delete them.
 */
final class DisplayListRangeRefusalContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private int allocatedBase;
    private int allocatedRange;

    @AfterEach
    void cleanup() {
        if (allocatedBase > 0) {
            GLSMDraws.glDeleteLists(allocatedBase, allocatedRange);
            allocatedBase = 0;
            allocatedRange = 0;
        }
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertRefused(String spelling) {
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records GL_INVALID_VALUE");
    }

    private void assertNoError(String spelling) {
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records no error");
    }

    private int allocate(int range) {
        int base = GLSMDraws.glGenLists(range);
        assertTrue(base > 0, "a positive range generates a base name");
        allocatedBase = base;
        allocatedRange = range;
        return base;
    }

    @Test
    void negativeRangesRecordInvalidValueAndMoveNoNameInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();
            int base = allocate(2);
            assertTrue(GLSMDraws.glIsList(base), "the first generated name is a list");
            assertTrue(GLSMDraws.glIsList(base + 1), "the range is contiguous");
            assertNoError("glGenLists(2) (BYPASS_CACHE=" + bypass + ")");

            for (int bad : new int[] {-1, -2, Integer.MIN_VALUE}) {
                assertEquals(0, GLSMDraws.glGenLists(bad),
                        "glGenLists(" + bad + ") generates nothing");
                assertRefused("glGenLists(" + bad + ") (BYPASS_CACHE=" + bypass + ")");
                GLSMDraws.glDeleteLists(base, bad);
                assertRefused("glDeleteLists(base, " + bad + ") (BYPASS_CACHE=" + bypass + ")");
                assertTrue(GLSMDraws.glIsList(base),
                        "a refused delete leaves the first name allocated");
                assertTrue(GLSMDraws.glIsList(base + 1),
                        "a refused delete leaves the second name allocated");
            }

            assertEquals(0, GLSMDraws.glGenLists(0), "range 0 generates nothing");
            assertNoError("glGenLists(0)");
            GLSMDraws.glDeleteLists(base, 0);
            assertNoError("glDeleteLists(base, 0)");
            assertTrue(GLSMDraws.glIsList(base), "a zero delete deletes nothing");

            GLSMDraws.glDeleteLists(base, 2);
            assertNoError("glDeleteLists(base, 2)");
            assertFalse(GLSMDraws.glIsList(base), "a valid delete frees the first name");
            assertFalse(GLSMDraws.glIsList(base + 1), "a valid delete frees the second name");
            allocatedBase = 0;
            allocatedRange = 0;
        }
    }

    @Test
    void captureAndHintRoutesConvergeWithTheSeat() throws Exception {
        DirectGlExecutor.EXECUTOR.getError();
        int base = allocate(1);

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry entry = ctor.newInstance();
        Method dispatch = DirectGlCaptureEntry.class
                .getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();

        long[] args = new long[16];
        args[0] = -2;
        assertEquals(0L, (Long) dispatch.invoke(entry,
                DirectGlCaptureEntry.row(ids.get("glGenLists")), args),
                "capture glGenLists(-2) generates nothing");
        assertRefused("capture glGenLists(-2)");

        args[0] = 0;
        assertEquals(0L, (Long) dispatch.invoke(entry,
                DirectGlCaptureEntry.row(ids.get("glGenLists")), args),
                "capture glGenLists(0) generates nothing");
        assertNoError("capture glGenLists(0)");

        args[0] = base;
        args[1] = -1;
        dispatch.invoke(entry, DirectGlCaptureEntry.row(ids.get("glDeleteLists")), args);
        assertRefused("capture glDeleteLists(base, -1)");
        assertTrue(GLSMDraws.glIsList(base), "a refused capture delete frees nothing");

        DirectGlCaptureEntry.deleteListsRoute(base, -1);
        assertRefused("hint deleteListsRoute(base, -1)");
        assertTrue(GLSMDraws.glIsList(base), "a refused hint delete frees nothing");
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        DirectGlExecutor.EXECUTOR.getError();
        int base = allocate(1);
        int compileList = GLSMDraws.glGenLists(1);
        assertTrue(compileList > 0, "a positive range generates the compile target");
        try {
            DisplayListManager.glNewList(compileList, GL_COMPILE);
            assertEquals(0, GLSMDraws.glGenLists(-1),
                    "glGenLists(-1) inside GL_COMPILE generates nothing");
            assertRefused("glGenLists(-1) inside GL_COMPILE");
            GLSMDraws.glDeleteLists(base, -1);
            assertRefused("glDeleteLists(base, -1) inside GL_COMPILE");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(compileList);
            assertNoError("replaying the list");
            assertTrue(GLSMDraws.glIsList(base),
                    "a refused delete inside a list frees nothing");

            DisplayListManager.glNewList(compileList, GL_COMPILE_AND_EXECUTE);
            GLSMDraws.glDeleteLists(base, -1);
            assertRefused("glDeleteLists(base, -1) inside GL_COMPILE_AND_EXECUTE");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(compileList);
            assertNoError("replaying the compile-and-execute list");
            assertTrue(GLSMDraws.glIsList(base),
                    "the refused delete still frees nothing after replay");
        } finally {
            GLSMDraws.glDeleteLists(compileList, 1);
        }
    }
}
