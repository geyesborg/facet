package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.stacks.BooleanStateStack;
import org.soutalab.facet.glcompat.stacks.LightModelStateStack;
import org.soutalab.facet.glcompat.stacks.LightStateStack;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * Pins the Lane 2 <-> Lane 3 fixed-function lighting bridge (#1541 / #1130):
 * <ul>
 *   <li>{@link DirectGlStateTracker#syncFromRegister} seeds {@link GLStateManager} lighting enable,
 *       color-material, GL_LIGHT0/GL_LIGHT1 enables, directions, diffuse, and scene ambient from
 *       {@link Lane2ImmediateState}, incrementing {@link DirectGlStateTracker#lightingSyncCount()}.</li>
 *   <li>{@link DirectGlStateTracker#syncToRegister} writes back lighting enable toggles left by
 *       a Lane 3 excursion so subsequent Lane 2 draws see the exact lighting state the mod left.</li>
 * </ul>
 */
final class DirectGlLightingSyncContractTest {

    private static final float EPS = 1.0e-5f;

    @BeforeEach
    void resetState() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Lane2StateMirror.current().reset();
        GLStateManager.getLightingState().setEnabled(false);
        GLStateManager.getColorMaterial().setEnabled(false);
        BooleanStateStack[] lights = GLStateManager.getLightStates();
        for (int i = 0; i < 2 && i < lights.length; i++) {
            lights[i].setEnabled(false);
        }
    }

    @AfterEach
    void cleanup() {
        Lane2StateMirror.current().reset();
        GLStateManager.getLightingState().setEnabled(false);
        GLStateManager.getColorMaterial().setEnabled(false);
    }

    @Test
    void syncFromRegisterSeedsGlsmLightingFromLane2ImmediateState() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        Lane2ImmediateState immediate = mirror.immediate();
        immediate.lightingEnabled(true);
        immediate.lightEnabled(0, true);
        immediate.lightEnabled(1, true);
        immediate.setLightPosition(0, 0.2f, 1.0f, -0.7f);
        immediate.setLightPosition(1, -0.2f, 1.0f, 0.7f);
        immediate.setLightDiffuse(0, 0.6f, 0.6f, 0.6f);
        immediate.setLightDiffuse(1, 0.6f, 0.6f, 0.6f);
        immediate.setLightAmbient(0.4f, 0.4f, 0.4f);

        long beforeCount = DirectGlStateTracker.lightingSyncCount();
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.syncFromRegister(mirror.register());

        assertTrue(DirectGlStateTracker.lightingSyncCount() > beforeCount,
                "syncFromRegister must increment lightingSyncCount");
        assertTrue(GLStateManager.getLightingState().isEnabled(),
                "GL_LIGHTING must be seeded from Lane2ImmediateState");
        assertTrue(GLStateManager.getColorMaterial().isEnabled(),
                "GL_COLOR_MATERIAL must be enabled when lighting is active");
        BooleanStateStack[] lights = GLStateManager.getLightStates();
        assertTrue(lights[0].isEnabled(), "GL_LIGHT0 must be seeded enabled");
        assertTrue(lights[1].isEnabled(), "GL_LIGHT1 must be seeded enabled");

        LightStateStack[] data = GLStateManager.getLightDataStates();
        assertEquals(0.2f, data[0].position.x, EPS);
        assertEquals(1.0f, data[0].position.y, EPS);
        assertEquals(-0.7f, data[0].position.z, EPS);
        assertEquals(0.0f, data[0].position.w, EPS);
        assertEquals(0.6f, data[0].diffuse.x, EPS);
        assertEquals(-0.2f, data[1].position.x, EPS);
        assertEquals(0.7f, data[1].position.z, EPS);

        LightModelStateStack model = GLStateManager.getLightModel();
        assertEquals(0.4f, model.ambient.x, EPS);
        assertEquals(0.4f, model.ambient.y, EPS);
        assertEquals(0.4f, model.ambient.z, EPS);
        assertEquals(1.0f, model.ambient.w, EPS);
    }

    @Test
    void syncFromRegisterPropagatesDisableLightingForGlowDraws() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        Lane2ImmediateState immediate = mirror.immediate();
        GLStateManager.getLightingState().setEnabled(true);
        GLStateManager.getLightStates()[0].setEnabled(true);
        immediate.lightingEnabled(false);
        immediate.lightEnabled(0, false);

        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.syncFromRegister(mirror.register());

        assertFalse(GLStateManager.getLightingState().isEnabled(),
                "GL_LIGHTING=false (e.g. GVCR2 RenderExhaust glow) must reach GLSM");
        assertFalse(GLStateManager.getLightStates()[0].isEnabled(),
                "GL_LIGHT0=false must reach GLSM");
    }

    @Test
    void syncToRegisterWritesBackLightingEnableToggles() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        Lane2ImmediateState immediate = mirror.immediate();
        immediate.lightingEnabled(true);
        immediate.lightEnabled(0, true);
        immediate.lightEnabled(1, false);

        GLStateManager.getLightingState().setEnabled(false);
        GLStateManager.getLightStates()[0].setEnabled(false);
        GLStateManager.getLightStates()[1].setEnabled(true);

        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.syncToRegister(mirror.register());

        assertFalse(immediate.lightingEnabled(), "syncToRegister must write back GL_LIGHTING");
        assertFalse(immediate.lightEnabled(0), "syncToRegister must write back GL_LIGHT0");
        assertTrue(immediate.lightEnabled(1), "syncToRegister must write back GL_LIGHT1");
    }
}
