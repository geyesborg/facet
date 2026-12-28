package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Refusal contract for glPatchParameteri / glPatchParameterfv: the only
 * integer patch pname is GL_PATCH_VERTICES and the only float patch pnames
 * are GL_PATCH_DEFAULT_OUTER_LEVEL / GL_PATCH_DEFAULT_INNER_LEVEL. An
 * undefined pname records GL_INVALID_ENUM and a non-positive patch vertex
 * count records GL_INVALID_VALUE; either refusal leaves the recorded patch
 * state and the batch-state generation unchanged. The raw transformer route
 * and display-list replay both converge on these GLSM seats. Display lists
 * record first: GL_COMPILE records silently and errors on replay,
 * GL_COMPILE_AND_EXECUTE errors at once and again on replay. Defined pnames
 * with valid values still land.
 */
final class PatchParameterRefusalContractTest {

    private static final int GL_PATCH_VERTICES = 0x8E72;
    private static final int GL_PATCH_DEFAULT_OUTER_LEVEL = 0x8E74;
    private static final int GL_PATCH_DEFAULT_INNER_LEVEL = 0x8E75;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;

    @Test
    void refusedPatchParametersRecordTheirErrorAndMoveNoState() {
        GLContextState ctx = GLStateManager.ctx();
        int savedVertices = ctx.patchVertices;
        float[] savedOuter = ctx.patchDefaultOuterLevel.clone();
        float[] savedInner = ctx.patchDefaultInnerLevel.clone();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            // Drain any error an earlier test class left pending, so the
            // clean-state assertions below judge only this test's calls.
            DirectGlExecutor.EXECUTOR.getError();
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, 7);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "a defined pname with a positive count records no error");
                GLSMRasterizer.glPatchParameterfv(GL_PATCH_DEFAULT_OUTER_LEVEL,
                        new float[] {0.5f, 1.5f, 2.5f, 3.5f});
                GLSMRasterizer.glPatchParameterfv(GL_PATCH_DEFAULT_INNER_LEVEL,
                        FloatBuffer.wrap(new float[] {4.5f, 5.5f}));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "defined float pnames record no error");
                int generation = ctx.batchStateGeneration;

                GLSMRasterizer.glPatchParameteri(0x1234, 9);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined integer pname records GL_INVALID_ENUM");
                GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, 0);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "a zero patch vertex count records GL_INVALID_VALUE");
                GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, -3);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "a negative patch vertex count records GL_INVALID_VALUE");
                GLSMRasterizer.glPatchParameteri(0x1234, 0);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined pname is refused before its value is judged");
                GLSMRasterizer.glPatchParameterfv(GL_PATCH_VERTICES,
                        new float[] {9.0f, 9.0f, 9.0f, 9.0f});
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "GL_PATCH_VERTICES is not a float patch pname");
                GLSMRasterizer.glPatchParameterfv(0x1234,
                        FloatBuffer.wrap(new float[] {9.0f, 9.0f}));
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined float pname records GL_INVALID_ENUM");

                assertEquals(7, ctx.patchVertices,
                        "refused calls leave the recorded vertex count unchanged");
                assertArrayEquals(new float[] {0.5f, 1.5f, 2.5f, 3.5f},
                        ctx.patchDefaultOuterLevel,
                        "refused calls leave the outer levels unchanged");
                assertArrayEquals(new float[] {4.5f, 5.5f},
                        ctx.patchDefaultInnerLevel,
                        "refused calls leave the inner levels unchanged");
                if (!bypass) {
                    // The bypass query delegates to the executor tracker,
                    // which does not answer GL_PATCH_VERTICES yet; the
                    // recorded count above is the seat in that mode.
                    assertEquals(7, GLSMQueries.glGetInteger(GL_PATCH_VERTICES),
                            "refused calls leave the query answer unchanged");
                }
                assertEquals(generation, ctx.batchStateGeneration,
                        "refused calls do not bump the batch-state generation");

                GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, 1);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the smallest valid count records no error");
                assertEquals(1, ctx.patchVertices,
                        "the smallest valid count lands on the seat");
            }
        } finally {
            ctx.patchVertices = savedVertices;
            System.arraycopy(savedOuter, 0, ctx.patchDefaultOuterLevel, 0, savedOuter.length);
            System.arraycopy(savedInner, 0, ctx.patchDefaultInnerLevel, 0, savedInner.length);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void refusedPatchParametersCompileSilentlyAndRecordOnReplay() {
        GLContextState ctx = GLStateManager.ctx();
        int savedVertices = ctx.patchVertices;
        float[] savedOuter = ctx.patchDefaultOuterLevel.clone();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        int compileListId = 780271;
        int compileAndExecuteListId = 780272;
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = false;
            GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, 7);
            GLSMRasterizer.glPatchParameterfv(GL_PATCH_DEFAULT_OUTER_LEVEL,
                    new float[] {0.5f, 1.5f, 2.5f, 3.5f});
            DirectGlExecutor.EXECUTOR.getError();

            DisplayListManager.glNewList(compileListId, GL_COMPILE);
            GLSMRasterizer.glPatchParameteri(GL_PATCH_VERTICES, 0);
            GLSMRasterizer.glPatchParameterfv(0x1234, new float[] {9.0f, 9.0f, 9.0f, 9.0f});
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling refused patch parameters records no error");
            assertEquals(7, ctx.patchVertices,
                    "compiling a refused count leaves the seat unchanged");
            DisplayListManager.glCallList(compileListId);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused count records GL_INVALID_VALUE first");
            assertEquals(7, ctx.patchVertices,
                    "replaying a refused count leaves the seat unchanged");
            assertArrayEquals(new float[] {0.5f, 1.5f, 2.5f, 3.5f},
                    ctx.patchDefaultOuterLevel,
                    "replaying a refused pname leaves the outer levels unchanged");

            DisplayListManager.glNewList(compileAndExecuteListId, GL_COMPILE_AND_EXECUTE);
            GLSMRasterizer.glPatchParameteri(0x1234, 9);
            DisplayListManager.glEndList();
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "compile-and-execute records GL_INVALID_ENUM at once");
            assertEquals(7, ctx.patchVertices);
            DisplayListManager.glCallList(compileAndExecuteListId);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the compile-and-execute list records GL_INVALID_ENUM again");
            assertEquals(7, ctx.patchVertices);
        } finally {
            DisplayListManager.glDeleteLists(compileListId, 1);
            DisplayListManager.glDeleteLists(compileAndExecuteListId, 1);
            DisplayListManager.abortIfLeaked();
            ctx.patchVertices = savedVertices;
            System.arraycopy(savedOuter, 0, ctx.patchDefaultOuterLevel, 0, savedOuter.length);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
