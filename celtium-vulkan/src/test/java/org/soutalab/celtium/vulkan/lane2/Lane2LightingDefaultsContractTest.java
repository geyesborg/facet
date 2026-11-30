package org.soutalab.celtium.vulkan.lane2;

import org.junit.jupiter.api.Test;

import org.soutalab.celtium.glcompat.states.LightModelState;
import org.soutalab.celtium.glcompat.states.LightState;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Seam T-5: the two fixed-function households must start from the same lighting state -
 * GL's own defaults, which the GLSM household's {@link LightState} / {@link LightModelState}
 * already keep exactly. {@link Lane2ImmediateState} used to zero-initialise its arrays, so
 * a caller that enabled GL_LIGHTING + GL_LIGHT0 without setting positions or colours (GL
 * promises it a (0, 0, 1) direction, a white diffuse and a 0.2 model ambient) lit nothing
 * on this lane and drew black. Vanilla hides the difference because
 * {@code RenderHelper.enableStandardItemLighting()} overwrites both lights every call.
 */
class Lane2LightingDefaultsContractTest {

    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_LIGHT1 = 0x4001;

    @Test
    void freshLane2LightingMatchesTheGlDefaultsTheGlsmHouseholdKeeps() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        LightState light0 = new LightState(GL_LIGHT0);
        LightState light1 = new LightState(GL_LIGHT1);
        LightModelState model = new LightModelState();

        // Against the GLSM household's fresh state (the cross-household agreement)...
        assertArrayEquals(new float[] {
                        light0.position.x, light0.position.y, light0.position.z,
                        light1.position.x, light1.position.y, light1.position.z},
                state.lightDirections(), 0.0f);
        assertArrayEquals(new float[] {
                        light0.diffuse.x, light0.diffuse.y, light0.diffuse.z,
                        light1.diffuse.x, light1.diffuse.y, light1.diffuse.z},
                state.lightDiffuse(), 0.0f);
        assertArrayEquals(new float[] {model.ambient.x, model.ambient.y, model.ambient.z},
                state.lightAmbient(), 0.0f);

        // ...and against the literal GL specification values, so a joint drift of both
        // households away from GL still fails here.
        assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f},
                state.lightDirections(), 0.0f);
        assertArrayEquals(new float[] {1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 0.0f},
                state.lightDiffuse(), 0.0f);
        assertArrayEquals(new float[] {0.2f, 0.2f, 0.2f}, state.lightAmbient(), 0.0f);
    }
}
