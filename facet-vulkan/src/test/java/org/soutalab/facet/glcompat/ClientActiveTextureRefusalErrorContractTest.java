package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused {@code glClientActiveTexture} records its GL error: an enum
 * outside {@code GL_TEXTURE0..GL_TEXTURE0+MAX_TEXTURE_UNITS-1} is
 * {@code GL_INVALID_ENUM} and leaves the client unit standing, where the
 * guard warned and returned silently so {@code glGetError} reported
 * {@code GL_NO_ERROR}. A defined unit past the tracked coordinate table
 * stays valid-but-untracked (warn, no error, unit unchanged), and the
 * tracked boundary units land with no error. Client state is not
 * compiled into a display list, so a refusal inside {@code GL_COMPILE}
 * errors at once and replaying the list records nothing.
 */
final class ClientActiveTextureRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780249;

    private final int savedUnit = GLStateManager.ctx().clientActiveTextureUnit;
    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        GLStateManager.ctx().clientActiveTextureUnit = savedUnit;
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void undefinedEnumsRecordInvalidEnumInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(1, GLStateManager.ctx().clientActiveTextureUnit);
            DirectGlExecutor.EXECUTOR.getError();

            for (int texture : new int[] {GL13.GL_TEXTURE0 - 1, 0, Integer.MIN_VALUE,
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS,
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS + 64}) {
                GLSMTextures.glClientActiveTexture(texture);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined enum " + texture + " records GL_INVALID_ENUM"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(1, GLStateManager.ctx().clientActiveTextureUnit,
                        "a refused enum must not move the client unit");
            }
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void trackedBoundaryUnitsLandAndUntrackedDefinedUnitStaysSilent() {
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0);
        assertEquals(0, GLStateManager.ctx().clientActiveTextureUnit);
        final int lastTracked = GLStateManager.MAX_TEXTURE_COORDS - 1;
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0 + lastTracked);
        assertEquals(lastTracked, GLStateManager.ctx().clientActiveTextureUnit,
                "the last tracked coordinate unit lands");
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "valid boundary units record no error");

        if (GLStateManager.MAX_TEXTURE_COORDS < GLStateManager.MAX_TEXTURE_UNITS) {
            GLSMTextures.glClientActiveTexture(
                    GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_COORDS);
            assertEquals(lastTracked, GLStateManager.ctx().clientActiveTextureUnit,
                    "a defined but untracked unit leaves the client unit standing");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a defined but untracked unit is not refused as undefined");
        }
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnceAndReplayIsSilent() {
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE1);
        DirectGlExecutor.EXECUTOR.getError();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0 - 1);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "client state executes immediately, even during GL_COMPILE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "the refusal was not compiled into the list, so replay is silent");
        assertEquals(1, GLStateManager.ctx().clientActiveTextureUnit);

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMTextures.glClientActiveTexture(
                GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the client-state refusal again");
        assertEquals(1, GLStateManager.ctx().clientActiveTextureUnit);
    }
}
