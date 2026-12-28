package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * Refusal contract for glProvokingVertex: GL defines only
 * GL_FIRST_VERTEX_CONVENTION and GL_LAST_VERTEX_CONVENTION. An undefined mode
 * records GL_INVALID_ENUM and leaves the recorded convention and the
 * batch-state generation unchanged, on the GLSM seat, the raw
 * NativeRasterState route and the capture route alike (all three converge on
 * the one seat). Display lists record first: GL_COMPILE records silently and
 * errors on replay, GL_COMPILE_AND_EXECUTE errors at once and again on
 * replay. Both defined conventions still land.
 */
final class ProvokingVertexRefusalContractTest {

    private static final int GL_FIRST_VERTEX_CONVENTION = 0x8E4D;
    private static final int GL_LAST_VERTEX_CONVENTION = 0x8E4E;
    private static final int GL_PROVOKING_VERTEX = 0x8E4F;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;

    private static final class CaptureHarness implements AutoCloseable {
        private final DirectGlCaptureEntry stub;
        private final Field installed;
        private final DirectGlCaptureEntry previous;

        CaptureHarness() throws Exception {
            var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            this.stub = constructor.newInstance();
            this.installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
            this.installed.setAccessible(true);
            this.previous = (DirectGlCaptureEntry) this.installed.get(null);
            this.installed.set(null, this.stub);
        }

        void call(String name, long... callArgs) throws Exception {
            Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                    "dispatchArgs", GlFn.class, long[].class);
            dispatch.setAccessible(true);
            long[] args = new long[16];
            System.arraycopy(callArgs, 0, args, 0, callArgs.length);
            dispatch.invoke(this.stub, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
        }

        @Override
        public void close() throws Exception {
            this.installed.set(null, this.previous);
        }
    }

    @Test
    void undefinedModeRecordsInvalidEnumAndMovesNoStateOnEveryRoute() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        int savedMode = ctx.provokingVertexMode;
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            // Drain any error an earlier test class left pending, so the
            // clean-state assertions below judge only this test's calls.
            DirectGlExecutor.EXECUTOR.getError();
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMRasterizer.glProvokingVertex(GL_FIRST_VERTEX_CONVENTION);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "a defined convention records no error");
                int generation = ctx.batchStateGeneration;

                GLSMRasterizer.glProvokingVertex(0x1234);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined mode records GL_INVALID_ENUM");
                assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                        "a refused mode leaves the recorded convention unchanged");
                if (!bypass) {
                    // The bypass query delegates to the executor tracker,
                    // which does not answer GL_PROVOKING_VERTEX yet; the
                    // recorded convention above is the seat in that mode.
                    assertEquals(GL_FIRST_VERTEX_CONVENTION,
                            GLSMQueries.glGetInteger(GL_PROVOKING_VERTEX),
                            "a refused mode leaves the query answer unchanged");
                }
                assertEquals(generation, ctx.batchStateGeneration,
                        "a refused mode does not bump the batch-state generation");

                NativeRasterState.glProvokingVertex(0);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "the raw route records GL_INVALID_ENUM");
                assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                        "the raw route must not move the seat on refusal");

                try (CaptureHarness capture = new CaptureHarness()) {
                    capture.call("glProvokingVertex", 0x0404L);
                    assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                            "captured glProvokingVertex records GL_INVALID_ENUM");
                    assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                            "captured glProvokingVertex must not move the seat on refusal");
                }

                GLSMRasterizer.glProvokingVertex(GL_LAST_VERTEX_CONVENTION);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the other defined convention records no error");
                assertEquals(GL_LAST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                        "the other defined convention lands on the seat");
                if (!bypass) {
                    assertEquals(GL_LAST_VERTEX_CONVENTION,
                            GLSMQueries.glGetInteger(GL_PROVOKING_VERTEX));
                }
            }
        } finally {
            GLSMRasterizer.glProvokingVertex(savedMode);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void refusedModeCompilesSilentlyAndRecordsOnReplay() {
        GLContextState ctx = GLStateManager.ctx();
        int savedMode = ctx.provokingVertexMode;
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        int compileListId = 780241;
        int compileAndExecuteListId = 780242;
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = false;
            GLSMRasterizer.glProvokingVertex(GL_FIRST_VERTEX_CONVENTION);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(compileListId, GL_COMPILE);
            GLSMRasterizer.glProvokingVertex(0x1234);
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused mode records no error");
            assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                    "compiling a refused mode leaves the seat unchanged");
            DisplayListManager.glCallList(compileListId);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused mode records GL_INVALID_ENUM");
            assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode,
                    "replaying a refused mode leaves the seat unchanged");

            DisplayListManager.glNewList(compileAndExecuteListId, GL_COMPILE_AND_EXECUTE);
            GLSMRasterizer.glProvokingVertex(0x1234);
            DisplayListManager.glEndList();
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "compile-and-execute records GL_INVALID_ENUM at once");
            assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode);
            DisplayListManager.glCallList(compileAndExecuteListId);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the compile-and-execute list records GL_INVALID_ENUM again");
            assertEquals(GL_FIRST_VERTEX_CONVENTION, ctx.provokingVertexMode);
        } finally {
            DisplayListManager.glDeleteLists(compileListId, 1);
            DisplayListManager.glDeleteLists(compileAndExecuteListId, 1);
            DisplayListManager.abortIfLeaked();
            GLSMRasterizer.glProvokingVertex(savedMode);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
