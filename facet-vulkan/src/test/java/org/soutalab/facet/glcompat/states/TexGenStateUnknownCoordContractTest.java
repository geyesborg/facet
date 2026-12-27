package org.soutalab.facet.glcompat.states;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Only GL_S/GL_T/GL_R/GL_Q name a texgen coordinate; anything else is
 * GL_INVALID_ENUM and state is unchanged. setMode already ignores an
 * unknown coord, but the plane accessors aliased it to the S plane, so
 * glTexGen with a bad coord overwrote the S object/eye planes and
 * glGetTexGen read them back as if they belonged to that coord.
 */
class TexGenStateUnknownCoordContractTest {

    private static final int UNKNOWN = GL11.GL_TEXTURE_GEN_MODE;
    private static final float[] PLANE = {2f, 3f, 5f, 7f};

    @Test
    void unknownCoordObjectPlaneWriteLeavesSUntouched() {
        TexGenState state = new TexGenState();
        state.setObjectPlane(UNKNOWN, PLANE);
        assertArrayEquals(new float[]{1f, 0f, 0f, 0f}, state.getObjectPlane(GL11.GL_S));
    }

    @Test
    void unknownCoordEyePlaneWriteLeavesSUntouched() {
        TexGenState state = new TexGenState();
        state.setEyePlane(UNKNOWN, PLANE, new Matrix4f());
        assertArrayEquals(new float[]{1f, 0f, 0f, 0f}, state.getEyePlane(GL11.GL_S));
    }

    @Test
    void unknownCoordReadsZeroNotTheSPlane() {
        TexGenState state = new TexGenState();
        state.setObjectPlane(GL11.GL_S, PLANE);
        state.setEyePlane(GL11.GL_S, PLANE, new Matrix4f());
        assertArrayEquals(new float[4], state.getObjectPlane(UNKNOWN));
        assertArrayEquals(new float[4], state.getEyePlane(UNKNOWN));
        assertNotSame(state.getObjectPlane(GL11.GL_S), state.getObjectPlane(UNKNOWN));
    }

    @Test
    void knownCoordsStillRoundTrip() {
        TexGenState state = new TexGenState();
        state.setObjectPlane(GL11.GL_T, PLANE);
        assertArrayEquals(PLANE, state.getObjectPlane(GL11.GL_T));
        state.setEyePlane(GL11.GL_Q, PLANE, new Matrix4f());
        assertArrayEquals(PLANE, state.getEyePlane(GL11.GL_Q));
        assertArrayEquals(new float[]{1f, 0f, 0f, 0f}, state.getObjectPlane(GL11.GL_S));
    }

    @Test
    void unknownCoordModeStillIgnored() {
        TexGenState state = new TexGenState();
        state.setMode(UNKNOWN, GL11.GL_OBJECT_LINEAR);
        assertEquals(0, state.getMode(UNKNOWN));
        state.setMode(GL11.GL_R, GL11.GL_EYE_LINEAR);
        assertEquals(GL11.GL_EYE_LINEAR, state.getMode(GL11.GL_R));
    }
}
