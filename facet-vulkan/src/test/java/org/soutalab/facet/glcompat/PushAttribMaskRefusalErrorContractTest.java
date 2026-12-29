package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.GlsmAttribStacks;

/**
 * A glPushAttrib mask carrying an undefined bit is GL_INVALID_VALUE
 * with nothing pushed, on both the GLSM seat and the raw capture
 * route. Unguarded, the push landed with the undefined bits in the
 * saved mask (and, on the capture route, in the mask census) and
 * glGetError reported GL_NO_ERROR. The defined bits are the twenty
 * GL_ALL_ATTRIB_BITS groups plus GL_MULTISAMPLE_BIT; mask 0, the
 * all-groups mask, GL_MULTISAMPLE_BIT alone and the -1 all-bits
 * spelling this codebase treats as GL_ALL_ATTRIB_BITS stay valid.
 * A compiled push records silently and errors on replay;
 * compile-and-execute errors at once and again on replay. Argument
 * validation runs before the stack-overflow guard, so an undefined
 * mask on a full stack is GL_INVALID_VALUE, not GL_STACK_OVERFLOW.
 */
final class PushAttribMaskRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_MULTISAMPLE_BIT = 0x20000000;
    private static final int ALL_GROUPS = 0x000FFFFF;
    // Id no other test in this module compiles, so the shared static
    // cache cannot collide.
    private static final int LIST_ID = 780232;

    private static final int[] INVALID_MASKS = {
            0x00100000,                 // first undefined bit above the groups
            0x40000000,                 // undefined high bit
            GL11.GL_ENABLE_BIT | 0x00100000,
            -2,                         // all bits except GL_CURRENT_BIT
    };

    private static final int[] VALID_MASKS = {
            0,
            8256,                       // vanilla GlStateManager.pushAttrib()
            ALL_GROUPS,
            GL_MULTISAMPLE_BIT,
            ALL_GROUPS | GL_MULTISAMPLE_BIT,
            -1,                         // the codebase's GL_ALL_ATTRIB_BITS
    };

    @BeforeEach
    void holder() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        DirectGlExecutor.EXECUTOR.getError();
    }

    @AfterEach
    void cleanup() {
        while (GLSMAttribStack.getAttribDepth() > 0) {
            GLSMAttribStack.glPopAttrib();
        }
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void glsmUndefinedMaskBitsRecordInvalidValueAndPushNothingInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the GLSM attribute stack starts empty");
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                for (int mask : INVALID_MASKS) {
                    GLSMAttribStack.glPushAttrib(mask);
                    assertEquals(GL11.GL_INVALID_VALUE,
                            DirectGlExecutor.EXECUTOR.getError(),
                            "mask 0x" + Integer.toHexString(mask)
                                    + " records GL_INVALID_VALUE"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(0, GLSMAttribStack.getAttribDepth(),
                            "a refused push leaves the depth unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                }
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
                for (int mask : VALID_MASKS) {
                    GLSMAttribStack.glPushAttrib(mask);
                    assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                            "valid mask 0x" + Integer.toHexString(mask)
                                    + " records no error (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(1, GLSMAttribStack.getAttribDepth(),
                            "a valid push moves the depth");
                    GLSMAttribStack.glPopAttrib();
                    assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                            "the matching pop records no error");
                    assertEquals(0, GLSMAttribStack.getAttribDepth(),
                            "the matching pop restores the depth");
                }
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void captureUndefinedMaskBitsRecordInvalidValueAndPushNothing() throws Exception {
        Field installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installedField.setAccessible(true);
        Object previousInstalled = installedField.get(null);
        var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object entry = constructor.newInstance();
        installedField.set(null, entry);
        Field pushesField = DirectGlCaptureEntry.class.getDeclaredField("attribPushes");
        pushesField.setAccessible(true);
        assertEquals(0, GlsmAttribStacks.current().serverDepth(),
                "the capture attribute stack starts empty");
        try {
            for (int mask : INVALID_MASKS) {
                DirectGlCaptureEntry.pushAttrib(mask);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "capture mask 0x" + Integer.toHexString(mask)
                                + " records GL_INVALID_VALUE");
                assertEquals(0, GlsmAttribStacks.current().serverDepth(),
                        "a refused capture push leaves the depth unchanged");
                assertEquals(0, pushesField.getInt(entry),
                        "a refused capture push moves no census counter");
            }
            for (int mask : VALID_MASKS) {
                DirectGlCaptureEntry.pushAttrib(mask);
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "valid capture mask 0x" + Integer.toHexString(mask)
                                + " records no error");
                assertEquals(1, GlsmAttribStacks.current().serverDepth(),
                        "a valid capture push moves the depth");
                DirectGlCaptureEntry.popAttrib();
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the matching capture pop records no error");
                assertEquals(0, GlsmAttribStacks.current().serverDepth(),
                        "the matching capture pop restores the depth");
            }
        } finally {
            while (GlsmAttribStacks.current().serverDepth() > 0) {
                DirectGlCaptureEntry.popAttrib();
            }
            installedField.set(null, previousInstalled);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void compiledUndefinedMaskErrorsOnlyWhenReplayExecutesIt() {
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the GLSM attribute stack starts empty");
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT | 0x00100000);
        DisplayListManager.glEndList();
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "compiling an undefined-mask push records no error");
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "compiling does not execute the push");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the push records GL_INVALID_VALUE");
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "replay leaves the depth unchanged");

        // Compile-and-execute records the push first, then errors at
        // once; replay re-enters the guard and errors again.
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMAttribStack.glPushAttrib(0x00100000);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "an undefined-mask push under compile-and-execute errors at once");
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "compile-and-execute pushes nothing");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "the refused push was recorded, so replay errors again");
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "replay still leaves the depth unchanged");
    }

    @Test
    void undefinedMaskOnAFullStackIsInvalidValueNotOverflow() {
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the GLSM attribute stack starts empty");
        try {
            while (GLSMAttribStack.getAttribDepth() < GLStateManager.MAX_ATTRIB_STACK_DEPTH) {
                GLSMAttribStack.glPushAttrib(0);
            }
            DirectGlExecutor.EXECUTOR.getError();
            GLSMAttribStack.glPushAttrib(0x00100000);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "argument validation runs before the overflow guard");
            assertEquals(GLStateManager.MAX_ATTRIB_STACK_DEPTH,
                    GLSMAttribStack.getAttribDepth(),
                    "the refused push leaves the full stack unchanged");
            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                    "a defined mask on the full stack still records GL_STACK_OVERFLOW");
        } finally {
            while (GLSMAttribStack.getAttribDepth() > 0) {
                GLSMAttribStack.glPopAttrib();
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
