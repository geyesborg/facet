package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.ffp.FragmentKey;
import org.soutalab.facet.glcompat.states.FogState;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/** The game's fog has to reach the generated programs: display lists, such as Advanced Rocketry's sky dome. */
final class DirectGlFogSeedContractTest {

    private final ImmediateFogState game = ImmediateFogState.current();

    @BeforeEach
    void reset() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Lane2StateMirror.current().reset();
        this.game.enabled(false);
        GLStateManager.getFogMode().setEnabled(false);
    }

    @AfterEach
    void restore() {
        this.game.parameter(0x0B65, 0x0800);
        this.game.parameter(0x0B62, 1.0F);
        this.game.parameter(0x0B63, 0.0F);
        this.game.parameter(0x0B64, 1.0F);
        this.game.color(0.0F, 0.0F, 0.0F, 1.0F);
        reset();
    }

    @Test
    void theGamesFogReachesTheGeneratedProgram() {
        skyFog();
        seed();

        FogState fog = GLStateManager.getFogState();
        assertEquals(0.0F, fog.getStart());
        assertEquals(96.0F, fog.getEnd());
        assertEquals(0.75F, (float) fog.getFogColor().x);
        assertEquals(0.5F, (float) fog.getFogColor().y);
        assertEquals(0.25F, (float) fog.getFogColor().z);
        assertEquals(FogState.DISTANCE_EYE_RADIAL, fog.getFogDistanceMode(), "the distance the game's own draws use");

        assertEquals(FragmentKey.FOG_LINEAR, fragmentFog());
        assertTrue(GLStateManager.getFogMode().isEnabled());
    }

    @Test
    void fogTurnedOffByTheGameIsOffInTheNextDraw() {
        skyFog();
        seed();
        this.game.enabled(false);
        seed();
        assertFalse(GLStateManager.getFogMode().isEnabled());
        assertEquals(FragmentKey.FOG_NONE, fragmentFog());
    }

    @Test
    void unchangedFogIsNotWrittenAgain() {
        skyFog();
        seed();
        int generation = GLStateManager.ctx().fragmentGeneration;
        seed();
        assertEquals(generation, GLStateManager.ctx().fragmentGeneration);
    }

    @Test
    void aListBeingCompiledDoesNotSwallowTheFog() {
        int list = GLStateManager.glGenLists(1);
        GLStateManager.glNewList(list, 0x1300);
        try {
            skyFog();
            seed();
            assertEquals(96.0F, GLStateManager.getFogState().getEnd());
        } finally {
            GLStateManager.glEndList();
        }
        GLStateManager.getFogState().setEnd(1.0F);
        GLStateManager.glCallList(list);
        assertEquals(1.0F, GLStateManager.getFogState().getEnd(), "the list holds no fog of its own");
        GLStateManager.glDeleteLists(list, 1);
    }

    /** What vanilla sets up before the sky: linear, from the eye to the view distance, in the horizon colour. */
    private void skyFog() {
        this.game.enabled(true);
        this.game.parameter(0x0B65, 0x2601);
        this.game.parameter(0x0B63, 0.0F);
        this.game.parameter(0x0B64, 96.0F);
        this.game.color(0.75F, 0.5F, 0.25F, 1.0F);
    }

    private static void seed() {
        new DirectGlRuntime().stateTracker.syncFromRegister(Lane2StateMirror.current().register());
    }

    private static int fragmentFog() {
        long[] packed = new long[16];
        FragmentKey.packFromState(packed);
        return (int) (packed[0] & 0x3);
    }
}
