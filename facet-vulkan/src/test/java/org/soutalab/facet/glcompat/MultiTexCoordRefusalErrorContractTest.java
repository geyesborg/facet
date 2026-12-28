package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.ffp.ShaderManager;

/**
 * A refused {@code glMultiTexCoord2f} records its GL error: a target outside
 * {@code GL_TEXTURE0..GL_TEXTURE0+MAX_TEXTURE_UNITS-1} is
 * {@code GL_INVALID_ENUM} and moves no current coordinate, where the guard
 * only rejected the exit capture so {@code glGetError} reported
 * {@code GL_NO_ERROR}. A defined unit past the tracked coordinate table
 * (units 0-3) stays valid-but-untracked with no error, and the tracked
 * boundary units land. A current texcoord has no display-list command here
 * (valid calls bake into the captured geometry), so a refusal inside
 * {@code GL_COMPILE} stays silent and replay records nothing, while
 * compile-and-execute errors at once.
 */
final class MultiTexCoordRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780251;

    private final float savedPrimaryS = ShaderManager.getCurrentTexCoord(0).x;
    private final float savedPrimaryT = ShaderManager.getCurrentTexCoord(0).y;
    private final float savedUnit2S = ShaderManager.getCurrentTexCoord(2).x;
    private final float savedUnit2T = ShaderManager.getCurrentTexCoord(2).y;
    private final float savedUnit3S = ShaderManager.getCurrentTexCoord(3).x;
    private final float savedUnit3T = ShaderManager.getCurrentTexCoord(3).y;
    private final float savedLightmapX = GLStateManager.ctx().lastBrightnessX;
    private final float savedLightmapY = GLStateManager.ctx().lastBrightnessY;
    private final boolean savedDirtyTexCoord = GLStateManager.ctx().dirtyTexCoordAttrib;
    private final boolean savedDirtyLightmap = GLStateManager.ctx().dirtyLightmapAttrib;
    private final boolean savedUnit23DuringDraw =
            GLStateManager.ctx().unit23TexCoordSetDuringDraw;
    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        ShaderManager.setCurrentTexCoord(0, savedPrimaryS, savedPrimaryT, 0.0f, 1.0f);
        ShaderManager.setCurrentTexCoord(2, savedUnit2S, savedUnit2T, 0.0f, 1.0f);
        ShaderManager.setCurrentTexCoord(3, savedUnit3S, savedUnit3T, 0.0f, 1.0f);
        final GLContextState ctx = GLStateManager.ctx();
        ctx.lastBrightnessX = savedLightmapX;
        ctx.lastBrightnessY = savedLightmapY;
        ctx.dirtyTexCoordAttrib = savedDirtyTexCoord;
        ctx.dirtyLightmapAttrib = savedDirtyLightmap;
        ctx.unit23TexCoordSetDuringDraw = savedUnit23DuringDraw;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertCoordinatesStanding(String where) {
        assertEquals(0.25f, ShaderManager.getCurrentTexCoord(0).x, where + ": primary s");
        assertEquals(0.75f, ShaderManager.getCurrentTexCoord(0).y, where + ": primary t");
        assertEquals(0.5f, ShaderManager.getCurrentTexCoord(2).x, where + ": unit 2 s");
        assertEquals(0.125f, ShaderManager.getCurrentTexCoord(2).y, where + ": unit 2 t");
        assertEquals(0.625f, ShaderManager.getCurrentTexCoord(3).x, where + ": unit 3 s");
        assertEquals(0.375f, ShaderManager.getCurrentTexCoord(3).y, where + ": unit 3 t");
        assertEquals(-1.0f, GLStateManager.ctx().lastBrightnessX, where + ": lightmap x");
        assertEquals(-2.0f, GLStateManager.ctx().lastBrightnessY, where + ": lightmap y");
    }

    private void seedCoordinates() {
        ShaderManager.setCurrentTexCoord(0, 0.25f, 0.75f, 0.0f, 1.0f);
        ShaderManager.setCurrentTexCoord(2, 0.5f, 0.125f, 0.0f, 1.0f);
        ShaderManager.setCurrentTexCoord(3, 0.625f, 0.375f, 0.0f, 1.0f);
        GLStateManager.ctx().lastBrightnessX = -1.0f;
        GLStateManager.ctx().lastBrightnessY = -2.0f;
        GLStateManager.ctx().dirtyTexCoordAttrib = false;
        GLStateManager.ctx().dirtyLightmapAttrib = false;
        GLStateManager.ctx().unit23TexCoordSetDuringDraw = false;
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void undefinedTargetsRecordInvalidEnumInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            seedCoordinates();
            final int generation = ShaderManager.getTexCoordGeneration();

            for (int target : new int[] {GL13.GL_TEXTURE0 - 1, 0, Integer.MIN_VALUE,
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS,
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS + 64}) {
                GLSMCurrentAttribs.glMultiTexCoord2f(target, 9.0f, 9.0f);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined target " + target + " records GL_INVALID_ENUM"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertCoordinatesStanding("refused target " + target);
            }
            // The double and short spellings converge on the same seat.
            GLSMCurrentAttribs.glMultiTexCoord2d(GL13.GL_TEXTURE0 - 1, 9.0, 9.0);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "glMultiTexCoord2d with an undefined target records GL_INVALID_ENUM");
            GLSMCurrentAttribs.glMultiTexCoord2s(
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS, (short) 9, (short) 9);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "glMultiTexCoord2s with an undefined target records GL_INVALID_ENUM");
            assertCoordinatesStanding("refused spellings");
            assertEquals(generation, ShaderManager.getTexCoordGeneration(),
                    "a refused target must not bump the texcoord generation");
            assertFalse(GLStateManager.ctx().dirtyTexCoordAttrib,
                    "a refused target must not dirty the primary coordinate");
            assertFalse(GLStateManager.ctx().dirtyLightmapAttrib,
                    "a refused target must not dirty the lightmap coordinate");
            assertFalse(GLStateManager.ctx().unit23TexCoordSetDuringDraw,
                    "a refused target must not mark a unit 2/3 write during draw");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void trackedBoundaryUnitsLandAndUntrackedDefinedUnitStaysSilent() {
        seedCoordinates();

        // Distinct from the seeded (0.25, 0.75) / (0.625, 0.375), so these
        // assertions fail if either valid-target write branch is a no-op.
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE0, 0.9f, 0.8f);
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE3, 0.7f, 0.6f);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "tracked boundary units record no error");
        assertEquals(0.9f, ShaderManager.getCurrentTexCoord(0).x, "unit 0 s landed");
        assertEquals(0.8f, ShaderManager.getCurrentTexCoord(0).y, "unit 0 t landed");
        assertEquals(0.7f, ShaderManager.getCurrentTexCoord(3).x, "unit 3 s landed");
        assertEquals(0.6f, ShaderManager.getCurrentTexCoord(3).y, "unit 3 t landed");
        assertEquals(0.5f, ShaderManager.getCurrentTexCoord(2).x,
                "unit 2 s untouched by boundary writes");
        assertEquals(0.125f, ShaderManager.getCurrentTexCoord(2).y,
                "unit 2 t untouched by boundary writes");
        assertEquals(-1.0f, GLStateManager.ctx().lastBrightnessX,
                "lightmap x untouched by boundary writes");
        assertEquals(-2.0f, GLStateManager.ctx().lastBrightnessY,
                "lightmap y untouched by boundary writes");

        if (4 < GLStateManager.MAX_TEXTURE_UNITS) {
            GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE0 + 4, 9.0f, 9.0f);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a defined but untracked unit is not refused as undefined");
            assertEquals(0.9f, ShaderManager.getCurrentTexCoord(0).x,
                    "untracked defined unit leaves unit 0 s standing");
            assertEquals(0.8f, ShaderManager.getCurrentTexCoord(0).y,
                    "untracked defined unit leaves unit 0 t standing");
            assertEquals(0.7f, ShaderManager.getCurrentTexCoord(3).x,
                    "untracked defined unit leaves unit 3 s standing");
            assertEquals(0.6f, ShaderManager.getCurrentTexCoord(3).y,
                    "untracked defined unit leaves unit 3 t standing");
        }
    }

    @Test
    void refusalInsideDisplayListCompileStaysSilentAndCompileAndExecuteErrors() {
        seedCoordinates();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE0 - 1, 9.0f, 9.0f);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE records no error at compile time");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "no texcoord command is compiled, so replay records nothing");
        assertCoordinatesStanding("compile refusal");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMCurrentAttribs.glMultiTexCoord2f(
                GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS, 9.0f, 9.0f);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the refusal again");
        assertCoordinatesStanding("compile-and-execute refusal");
    }
}
