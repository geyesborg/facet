package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

/**
 * A refused pointer-form {@code glCallLists} records its GL error and
 * calls no list. A negative count is {@code GL_INVALID_VALUE} and a name
 * type outside {@code GL_BYTE..GL_4_BYTES} is {@code GL_INVALID_ENUM};
 * both used to return silently, so {@code glGetError} reported
 * {@code GL_NO_ERROR}. Count is checked before type, and the type is
 * validated before the zero-count no-op, so count 0 with an undefined
 * type still records {@code GL_INVALID_ENUM} while count 0 with a
 * defined type (and the existing null-address guard) stays silent.
 * There is no display-list command for {@code glCallLists} itself (a
 * valid call records one CALL_LIST per decoded name), so a refusal
 * inside {@code GL_COMPILE} errors at once, bakes nothing, and replay
 * records no error, as the {@code glGenLists} refusal does. The capture
 * dispatch and hint routes converge on the same seat with no pre-check.
 */
final class CallListsRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_DOUBLE = 0x140A;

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

    private void assertError(int expected, String spelling) {
        assertEquals(expected, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records " + expected);
    }

    private int allocate(int range) {
        int base = GLSMDraws.glGenLists(range);
        assertTrue(base > 0, "a positive range generates a base name");
        allocatedBase = base;
        allocatedRange = range;
        return base;
    }

    /** Scratch names area: byte 0 and int 0 both name listBase + 0. */
    private static long scratchAddress(ByteBuffer scratch) {
        return MemoryUtil.memAddress(scratch);
    }

    @Test
    void negativeCountsAndUndefinedTypesRecordTheirErrorsInBothCacheModes() {
        ByteBuffer scratch = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        long address = scratchAddress(scratch);
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();
            int base = allocate(1);
            assertError(GL11.GL_NO_ERROR, "glGenLists(1) (BYPASS_CACHE=" + bypass + ")");

            for (int bad : new int[] {-1, -2, Integer.MIN_VALUE}) {
                GLSMDraws.glCallLists(bad, GL_UNSIGNED_BYTE, address);
                assertError(GL11.GL_INVALID_VALUE,
                        "glCallLists(" + bad + ", GL_UNSIGNED_BYTE) (BYPASS_CACHE=" + bypass + ")");
                assertTrue(GLSMDraws.glIsList(base), "a refused call frees nothing");
            }
            for (int badType : new int[] {0, 0x13FF, GL_DOUBLE, 0x140B, -1}) {
                GLSMDraws.glCallLists(1, badType, address);
                assertError(GL11.GL_INVALID_ENUM,
                        "glCallLists(1, 0x" + Integer.toHexString(badType)
                                + ") (BYPASS_CACHE=" + bypass + ")");
            }

            // Precedence and boundaries: count before type; type before
            // the zero-count no-op; defined zero/null stay silent.
            GLSMDraws.glCallLists(-1, GL_DOUBLE, address);
            assertError(GL11.GL_INVALID_VALUE, "negative count + undefined type");
            GLSMDraws.glCallLists(0, GL_DOUBLE, address);
            assertError(GL11.GL_INVALID_ENUM, "count 0 + undefined type");
            GLSMDraws.glCallLists(0, GL_UNSIGNED_BYTE, 0L);
            assertError(GL11.GL_NO_ERROR, "count 0 + defined type + null address");
            GLSMDraws.glCallLists(1, GL_UNSIGNED_BYTE, 0L);
            assertError(GL11.GL_NO_ERROR, "count 1 + defined type + null address");

            // Boundary defined types over the scratch name stay valid:
            // offset 0 against the standing list base calls at most an
            // undefined/empty list, which GL defines as a no-op.
            GLSMDraws.glCallLists(1, 0x1400, address);
            assertError(GL11.GL_NO_ERROR, "glCallLists(1, GL_BYTE)");
            GLSMDraws.glCallLists(1, 0x1409, address);
            assertError(GL11.GL_NO_ERROR, "glCallLists(1, GL_4_BYTES)");
            GLSMDraws.glCallLists(1, GL_UNSIGNED_INT, address);
            assertError(GL11.GL_NO_ERROR, "glCallLists(1, GL_UNSIGNED_INT)");

            GLSMDraws.glDeleteLists(base, 1);
            assertError(GL11.GL_NO_ERROR, "glDeleteLists(base, 1)");
            allocatedBase = 0;
            allocatedRange = 0;
        }
    }

    @Test
    void captureAndHintRoutesConvergeWithTheSeat() throws Exception {
        ByteBuffer scratch = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        long address = scratchAddress(scratch);
        DirectGlExecutor.EXECUTOR.getError();
        allocate(1);

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry entry = ctor.newInstance();
        Method dispatch = DirectGlCaptureEntry.class
                .getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();

        long[] args = new long[16];
        args[0] = -1;
        args[1] = GL_UNSIGNED_BYTE;
        args[2] = address;
        dispatch.invoke(entry, DirectGlCaptureEntry.row(ids.get("glCallLists")), args);
        assertError(GL11.GL_INVALID_VALUE, "capture glCallLists(-1, GL_UNSIGNED_BYTE)");

        args[0] = 1;
        args[1] = GL_DOUBLE;
        dispatch.invoke(entry, DirectGlCaptureEntry.row(ids.get("glCallLists")), args);
        assertError(GL11.GL_INVALID_ENUM, "capture glCallLists(1, GL_DOUBLE)");

        DirectGlCaptureEntry.callListsRoute(-1, GL_UNSIGNED_BYTE, address);
        assertError(GL11.GL_INVALID_VALUE, "hint callListsRoute(-1, GL_UNSIGNED_BYTE)");
        DirectGlCaptureEntry.callListsRoute(1, GL_DOUBLE, address);
        assertError(GL11.GL_INVALID_ENUM, "hint callListsRoute(1, GL_DOUBLE)");
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnceAndBakesNothing() {
        ByteBuffer scratch = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        long address = scratchAddress(scratch);
        DirectGlExecutor.EXECUTOR.getError();
        int compileList = allocate(1);
        try {
            DisplayListManager.glNewList(compileList, GL_COMPILE);
            GLSMDraws.glCallLists(-1, GL_UNSIGNED_BYTE, address);
            assertError(GL11.GL_INVALID_VALUE, "glCallLists(-1) inside GL_COMPILE");
            GLSMDraws.glCallLists(1, GL_DOUBLE, address);
            assertError(GL11.GL_INVALID_ENUM, "glCallLists(1, GL_DOUBLE) inside GL_COMPILE");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(compileList);
            assertError(GL11.GL_NO_ERROR, "replaying the compile list");

            DisplayListManager.glNewList(compileList, GL_COMPILE_AND_EXECUTE);
            GLSMDraws.glCallLists(-1, GL_UNSIGNED_BYTE, address);
            assertError(GL11.GL_INVALID_VALUE,
                    "glCallLists(-1) inside GL_COMPILE_AND_EXECUTE");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(compileList);
            assertError(GL11.GL_NO_ERROR, "replaying the compile-and-execute list");
        } finally {
            GLSMDraws.glDeleteLists(compileList, 1);
            allocatedBase = 0;
            allocatedRange = 0;
        }
    }
}
