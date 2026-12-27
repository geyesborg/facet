package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.GlsmAttribStacks;

/**
 * A refused attribute-stack call records its GL error, not just the
 * refusal: a push on a full stack is GL_STACK_OVERFLOW and a pop on an
 * empty stack is GL_STACK_UNDERFLOW, on both the GLSM entries
 * (glPushAttrib/glPopAttrib and the client pair) and the raw capture
 * route, each with the stack unchanged. The GLSM client pair warned and
 * ignored silently, the GLSM server pair let IllegalStateException escape
 * the GL call, and the capture route only counted the refusal in its
 * census, so glGetError reported GL_NO_ERROR for calls GL errors on. A
 * pop compiled into a display list records no error at compile time and
 * errors when replay executes it against an empty stack; under
 * compile-and-execute the call is recorded first and errors at once, so
 * replay errors again and a refused push followed by a pop replays at
 * the same depth it executed at.
 */
final class GLSMAttribStackRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780231;

    @BeforeEach
    void holder() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        DirectGlExecutor.EXECUTOR.getError();
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void glsmServerStackOverflowAndUnderflowRecordStackErrorsInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int depth0 = GLSMAttribStack.getAttribDepth();
        assertEquals(0, depth0, "the GLSM attribute stack starts empty");
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                int pushed = 0;
                try {
                    while (GLSMAttribStack.getAttribDepth() < GLStateManager.MAX_ATTRIB_STACK_DEPTH) {
                        GLSMAttribStack.glPushAttrib(0);
                        pushed++;
                        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                                "a push below the limit records no error"
                                        + " (BYPASS_CACHE=" + bypass + ")");
                    }
                    GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
                    assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                            "a push on a full stack records GL_STACK_OVERFLOW"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(GLStateManager.MAX_ATTRIB_STACK_DEPTH,
                            GLSMAttribStack.getAttribDepth(),
                            "a refused push leaves the depth unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                } finally {
                    for (int i = 0; i < pushed; i++) {
                        GLSMAttribStack.glPopAttrib();
                    }
                    DirectGlExecutor.EXECUTOR.getError();
                }
                assertEquals(depth0, GLSMAttribStack.getAttribDepth(),
                        "the overflow leg restores the starting depth");

                GLSMAttribStack.glPopAttrib();
                assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                        "a pop on an empty stack records GL_STACK_UNDERFLOW"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(0, GLSMAttribStack.getAttribDepth(),
                        "a refused pop leaves the depth unchanged"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertFalse(GLSMAttribStack.isPoppingAttributes(),
                        "a refused pop never flips poppingAttributes"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void glsmClientStackOverflowAndUnderflowRecordStackErrorsInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int depth0 = GLStateManager.ctx().clientAttribStackPointer;
        assertEquals(0, depth0, "the GLSM client attribute stack starts empty");
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                int pushed = 0;
                try {
                    while (GLStateManager.ctx().clientAttribStackPointer
                            < GLStateManager.CLIENT_ATTRIB_STACK_DEPTH) {
                        GLSMAttribStack.glPushClientAttrib(0);
                        pushed++;
                        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                                "a client push below the limit records no error"
                                        + " (BYPASS_CACHE=" + bypass + ")");
                    }
                    GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
                    assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                            "a client push on a full stack records GL_STACK_OVERFLOW"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(GLStateManager.CLIENT_ATTRIB_STACK_DEPTH,
                            GLStateManager.ctx().clientAttribStackPointer,
                            "a refused client push leaves the depth unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                } finally {
                    for (int i = 0; i < pushed; i++) {
                        GLSMAttribStack.glPopClientAttrib();
                    }
                    DirectGlExecutor.EXECUTOR.getError();
                }
                assertEquals(depth0, GLStateManager.ctx().clientAttribStackPointer,
                        "the client overflow leg restores the starting depth");

                GLSMAttribStack.glPopClientAttrib();
                assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                        "a client pop on an empty stack records GL_STACK_UNDERFLOW"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(0, GLStateManager.ctx().clientAttribStackPointer,
                        "a refused client pop leaves the depth unchanged"
                                + " (BYPASS_CACHE=" + bypass + ")");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void captureStackOverflowAndUnderflowRecordStackErrors() throws Exception {
        Field installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installedField.setAccessible(true);
        Object previousInstalled = installedField.get(null);
        var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        installedField.set(null, constructor.newInstance());
        int serverDepth0 = GlsmAttribStacks.current().serverDepth();
        int clientDepth0 = GlsmAttribStacks.current().clientDepth();
        assertEquals(0, serverDepth0, "the capture attribute stack starts empty");
        assertEquals(0, clientDepth0, "the capture client stack starts empty");
        try {
            DirectGlCaptureEntry.popAttrib();
            assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                    "a capture pop with nothing pushed records GL_STACK_UNDERFLOW");
            assertEquals(0, GlsmAttribStacks.current().serverDepth(),
                    "a refused capture pop leaves the depth unchanged");
            DirectGlCaptureEntry.popClientAttrib();
            assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                    "a capture client pop with nothing pushed records GL_STACK_UNDERFLOW");
            assertEquals(0, GlsmAttribStacks.current().clientDepth(),
                    "a refused capture client pop leaves the depth unchanged");

            int pushed = 0;
            try {
                while (GlsmAttribStacks.current().serverDepth() < GlsmAttribStacks.MAX_DEPTH) {
                    DirectGlCaptureEntry.pushAttrib(0);
                    pushed++;
                    assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                            "a capture push below the bound records no error");
                }
                DirectGlCaptureEntry.pushAttrib(GL11.GL_ENABLE_BIT);
                assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                        "a capture push past the bound records GL_STACK_OVERFLOW");
                assertEquals(GlsmAttribStacks.MAX_DEPTH,
                        GlsmAttribStacks.current().serverDepth(),
                        "a refused capture push leaves the depth unchanged");
            } finally {
                for (int i = 0; i < pushed; i++) {
                    DirectGlCaptureEntry.popAttrib();
                }
                DirectGlExecutor.EXECUTOR.getError();
            }
            assertEquals(serverDepth0, GlsmAttribStacks.current().serverDepth(),
                    "the capture overflow leg restores the starting depth");

            int clientPushed = 0;
            try {
                while (GlsmAttribStacks.current().clientDepth() < GlsmAttribStacks.MAX_DEPTH) {
                    DirectGlCaptureEntry.pushClientAttrib();
                    clientPushed++;
                    assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                            "a capture client push below the bound records no error");
                }
                DirectGlCaptureEntry.pushClientAttrib();
                assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                        "a capture client push past the bound records GL_STACK_OVERFLOW");
                assertEquals(GlsmAttribStacks.MAX_DEPTH,
                        GlsmAttribStacks.current().clientDepth(),
                        "a refused capture client push leaves the depth unchanged");
            } finally {
                for (int i = 0; i < clientPushed; i++) {
                    DirectGlCaptureEntry.popClientAttrib();
                }
                DirectGlExecutor.EXECUTOR.getError();
            }
            assertEquals(clientDepth0, GlsmAttribStacks.current().clientDepth(),
                    "the capture client overflow leg restores the starting depth");
        } finally {
            installedField.set(null, previousInstalled);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void compiledPopErrorsOnlyWhenReplayExecutesIt() {
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the GLSM attribute stack starts empty");
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMAttribStack.glPopAttrib();
        DisplayListManager.glEndList();
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "compiling a pop records no error");
        assertEquals(0, GLSMAttribStack.getAttribDepth(), "compiling does not execute the pop");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the pop against an empty stack records GL_STACK_UNDERFLOW");
        assertEquals(0, GLSMAttribStack.getAttribDepth(), "replay leaves the depth unchanged");

        // Compile-and-execute records the pop first, then errors at once;
        // replay re-enters the guard and errors again.
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMAttribStack.glPopAttrib();
        assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                "a refused pop under compile-and-execute records GL_STACK_UNDERFLOW at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                "the refused pop was recorded, so replay errors again");
        assertEquals(0, GLSMAttribStack.getAttribDepth(), "replay still leaves the depth unchanged");
    }

    @Test
    void compileAndExecuteRefusedPushThenPopReplaysAtTheSameDepth() {
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the GLSM attribute stack starts empty");
        try {
            while (GLSMAttribStack.getAttribDepth() < GLStateManager.MAX_ATTRIB_STACK_DEPTH) {
                GLSMAttribStack.glPushAttrib(0);
            }
            DirectGlExecutor.EXECUTOR.getError();
            int full = GLStateManager.MAX_ATTRIB_STACK_DEPTH;

            // The push is refused live but must still be recorded: omitting
            // it while recording the pop makes replay pop an extra level.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused push under compile-and-execute records GL_STACK_OVERFLOW at once");
            assertEquals(full, GLSMAttribStack.getAttribDepth(),
                    "the refused push leaves the live depth unchanged");
            GLSMAttribStack.glPopAttrib();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the following pop executes without error");
            DisplayListManager.glEndList();
            assertEquals(full - 1, GLSMAttribStack.getAttribDepth(),
                    "compile-and-execute ends one level below full");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "replay pushes back to full, then pops, with no error");
            assertEquals(full - 1, GLSMAttribStack.getAttribDepth(),
                    "replay ends at the same depth compile-and-execute did");
        } finally {
            while (GLSMAttribStack.getAttribDepth() > 0) {
                GLSMAttribStack.glPopAttrib();
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
        assertEquals(0, GLSMAttribStack.getAttribDepth(),
                "the replay leg restores the starting depth");
    }
}
