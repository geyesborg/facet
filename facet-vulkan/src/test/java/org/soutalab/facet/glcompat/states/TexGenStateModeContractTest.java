package org.soutalab.facet.glcompat.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GL_TEXTURE_GEN_MODE accepts only GL_EYE_LINEAR, GL_OBJECT_LINEAR,
 * GL_SPHERE_MAP, GL_NORMAL_MAP and GL_REFLECTION_MAP; anything else is
 * GL_INVALID_ENUM and the recorded mode is unchanged. setMode recorded
 * every value, so glGetTexGen answered a refused mode back (including the
 * 0 a NaN float/double parameter casts to) and the caller bumped the
 * texgen generation on a GL no-op.
 */
class TexGenStateModeContractTest {

    @Test
    void invalidModeLeavesRecordedModeUnchanged() {
        TexGenState state = new TexGenState();
        assertTrue(state.setMode(GL11.GL_S, GL11.GL_OBJECT_LINEAR));
        assertFalse(state.setMode(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE));
        assertEquals(GL11.GL_OBJECT_LINEAR, state.getMode(GL11.GL_S));
        assertFalse(state.setMode(GL11.GL_S, 0));
        assertEquals(GL11.GL_OBJECT_LINEAR, state.getMode(GL11.GL_S));
        assertFalse(state.setMode(GL11.GL_S, -1));
        assertEquals(GL11.GL_OBJECT_LINEAR, state.getMode(GL11.GL_S));
    }

    @Test
    void everyDefinedModeRoundTrips() {
        TexGenState state = new TexGenState();
        int[] coords = {GL11.GL_S, GL11.GL_T, GL11.GL_R, GL11.GL_Q};
        int[] modes = {GL11.GL_EYE_LINEAR, GL11.GL_OBJECT_LINEAR, GL11.GL_SPHERE_MAP,
                GL13.GL_NORMAL_MAP};
        for (int i = 0; i < coords.length; i++) {
            assertTrue(state.setMode(coords[i], modes[i]));
            assertEquals(modes[i], state.getMode(coords[i]));
        }
        assertTrue(state.setMode(GL11.GL_Q, GL13.GL_REFLECTION_MAP));
        assertEquals(GL13.GL_REFLECTION_MAP, state.getMode(GL11.GL_Q));
    }

    @Test
    void unknownCoordReportsNotRecorded() {
        TexGenState state = new TexGenState();
        assertFalse(state.setMode(GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR));
        assertEquals(GL11.GL_EYE_LINEAR, state.getMode(GL11.GL_S));
    }

    @Test
    void freshStateCarriesTheGlInitialMode() {
        // GL's initial GL_TEXTURE_GEN_MODE is GL_EYE_LINEAR for S/T/R/Q; 0 is
        // not a defined mode and setMode itself refuses it, so a fresh state
        // must not answer it to glGetTexGen or encode no generation for an
        // enable-only draw.
        TexGenState state = new TexGenState();
        for (int coord : new int[] {GL11.GL_S, GL11.GL_T, GL11.GL_R, GL11.GL_Q}) {
            assertEquals(GL11.GL_EYE_LINEAR, state.getMode(coord));
        }
        // A refused write on a fresh state leaves the initial mode, not 0.
        assertFalse(state.setMode(GL11.GL_S, 0));
        assertFalse(state.setMode(GL11.GL_T, -1));
        assertEquals(GL11.GL_EYE_LINEAR, state.getMode(GL11.GL_S));
        assertEquals(GL11.GL_EYE_LINEAR, state.getMode(GL11.GL_T));
    }
}
