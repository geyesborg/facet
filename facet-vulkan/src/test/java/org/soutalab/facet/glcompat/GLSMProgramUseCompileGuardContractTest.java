package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * A glUseProgram recorded into a GL_COMPILE display list must not publish its program to
 * the Lane 2 register or move the live converter program: GL_COMPILE only records it.
 * Direct calls, COMPILE_AND_EXECUTE and replay keep executing the selection.
 */
final class GLSMProgramUseCompileGuardContractTest {

    private static final int GL_COMPILE = GL11.GL_COMPILE;
    private static final int GL_COMPILE_AND_EXECUTE = GL11.GL_COMPILE_AND_EXECUTE;
    private static final int LIST_ID = 780292;
    private static final int SECOND_LIST_ID = 780293;

    @Test
    void compileOnlyGlUseProgramDoesNotMoveLiveProgramOrRegister() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        GLContextState glCtx = GLStateManager.ctx();
        int savedActiveProgram = glCtx.activeProgram;
        int savedProgramGeneration = glCtx.programGeneration;
        int savedCurrentProgram = DirectGlExecutor.EXECUTOR.currentProgram();
        int savedGuestProgram = DirectGlExecutor.EXECUTOR.guestProgram();
        LightStateRegister register = Lane2StateMirror.current().register();
        int savedRegisterProgram = register.activeProgramId();
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        try {
            GLStateManager.BYPASS_CACHE = false;
            DirectGlDispatcher.attachRegister(null);
            register.setActiveProgramId(41);
            DirectGlExecutor.EXECUTOR.setGuestProgram(41);
            glCtx.activeProgram = 0;
            DirectGlCaptureEntry.useProgram(41);
            assertEquals(41, register.activeProgramId(), "premise: the direct route publishes the program");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            DirectGlCaptureEntry.useProgram(52);
            DisplayListManager.glEndList();
            assertEquals(41, register.activeProgramId(),
                    "GL_COMPILE must not publish the recorded program to the register");
            assertEquals(41, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "GL_COMPILE must not move the converter's guest program");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(52, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "replaying the list still executes the recorded program selection");

            DisplayListManager.glNewList(SECOND_LIST_ID, GL_COMPILE_AND_EXECUTE);
            DirectGlCaptureEntry.useProgram(63);
            DisplayListManager.glEndList();
            assertEquals(63, register.activeProgramId(),
                    "COMPILE_AND_EXECUTE publishes the selected program");
            assertEquals(63, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "COMPILE_AND_EXECUTE executes the selected program");

            DirectGlCaptureEntry.useProgram(74);
            assertEquals(74, register.activeProgramId(), "the direct route still publishes");
            assertEquals(74, DirectGlExecutor.EXECUTOR.guestProgram(), "the direct route still executes");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.glDeleteLists(SECOND_LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
            DirectGlDispatcher.attachRegister(previousRegister);
            register.setActiveProgramId(savedRegisterProgram);
            DirectGlExecutor.EXECUTOR.useGuestProgram(savedGuestProgram);
            DirectGlExecutor.EXECUTOR.useProgram(savedCurrentProgram);
            glCtx.activeProgram = savedActiveProgram;
            glCtx.programGeneration = savedProgramGeneration;
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
    }

    @Test
    void captureDispatchGlUseProgramCompileDoesNotPublishToMirror() throws Exception {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        GLContextState glCtx = GLStateManager.ctx();
        int savedActiveProgram = glCtx.activeProgram;
        int savedProgramGeneration = glCtx.programGeneration;
        int savedCurrentProgram = DirectGlExecutor.EXECUTOR.currentProgram();
        int savedGuestProgram = DirectGlExecutor.EXECUTOR.guestProgram();
        LightStateRegister register = Lane2StateMirror.current().register();
        int savedRegisterProgram = register.activeProgramId();
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previousEntry = installed.get(null);
        try {
            var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            installed.set(null, ctor.newInstance());
            GLStateManager.BYPASS_CACHE = false;
            DirectGlDispatcher.attachRegister(null);
            register.setActiveProgramId(66);
            DirectGlExecutor.EXECUTOR.setGuestProgram(66);
            glCtx.activeProgram = 0;

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            call("glUseProgram", 88);
            DisplayListManager.glEndList();
            assertEquals(66, register.activeProgramId(),
                    "the capture dispatch under GL_COMPILE must not publish the program");
            assertEquals(66, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "the capture dispatch under GL_COMPILE must not move the guest program");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(88, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "replaying the compiled dispatch command still executes it");
        } finally {
            installed.set(null, previousEntry);
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
            DirectGlDispatcher.attachRegister(previousRegister);
            register.setActiveProgramId(savedRegisterProgram);
            DirectGlExecutor.EXECUTOR.useGuestProgram(savedGuestProgram);
            DirectGlExecutor.EXECUTOR.useProgram(savedCurrentProgram);
            glCtx.activeProgram = savedActiveProgram;
            glCtx.programGeneration = savedProgramGeneration;
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
    }

    private static void call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
