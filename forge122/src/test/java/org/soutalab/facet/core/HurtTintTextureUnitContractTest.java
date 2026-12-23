package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.NativeTextureEnvironment;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Vanilla's hurt tint reaches the entity draws through the live route (#3655).
 *
 * <p>{@code RenderLivingBase.setBrightness} configures three texture units in turn: a modulate on unit 0, the red
 * interpolate on unit 1 and another modulate on unit 2. In single-table mode {@code GlStateManager.setActiveTexture}
 * moves only {@link RenderStateTable}'s unit, while the texture-env entries of {@link FacetGllessHint} used to file
 * under {@link NativeTextureBindings}' unit, which stayed at 0. All three landed on one unit, so the last modulate
 * replaced the red interpolate and no hurt entity was tinted.
 */
class HurtTintTextureUnitContractTest {

    private static final int ENV = 0x2300, MODE = 0x2200, COLOR = 0x2201, COMBINE = 0x8570;
    private static final int COMBINE_RGB = 0x8571, MODULATE = 0x2100, INTERPOLATE = 0x8575;

    private int savedTableUnit;
    private int savedBindingsUnit;

    @BeforeEach
    void setUp() {
        assumeTrue(RenderStateTable.SINGLE_TABLE, "the manager route owns the unit only in single-table mode");
        this.savedTableUnit = RenderStateTable.current().activeTextureUnit();
        this.savedBindingsUnit = NativeTextureBindings.current().activeUnit();
        NativeTextureBindings.current().activeUnit(0);
        unsetBrightness();
    }

    @AfterEach
    void restore() {
        unsetBrightness();
        RenderStateTable.current().setActiveTextureUnit(this.savedTableUnit);
        NativeTextureBindings.current().activeUnit(this.savedBindingsUnit);
    }

    @Test
    void hurtColourSurvivesTheLaterUnitAndClearsAfterwards() {
        NativeTextureEnvironment env = NativeTextureEnvironment.current();
        assertNull(env.combinedColor(), "no combine set, no tint");

        // RenderLivingBase.setBrightness, reduced to the writes the tint depends on.
        unit(0);
        combine(MODULATE);
        unit(1);
        combine(INTERPOLATE);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FacetGllessHint.glTexEnvPtr(ENV, COLOR,
                    org.lwjgl.system.MemoryUtil.memAddress(stack.floats(1.0f, 0.0f, 0.0f, 0.3f)));
        }
        unit(2);
        combine(MODULATE);
        unit(0);

        assertArrayEquals(new float[]{1.0f, 0.0f, 0.0f, 0.3f}, env.combinedColor(),
                "the red interpolate belongs to unit 1 and unit 2 must not replace it");
        assertEquals(MODULATE, env.unitParameter(0, COMBINE_RGB));
        assertEquals(INTERPOLATE, env.unitParameter(1, COMBINE_RGB));
        assertEquals(MODULATE, FacetGllessHint.glGetTexEnvI(ENV, COMBINE_RGB), "reads answer for the active unit");

        unsetBrightness();
        assertNull(env.combinedColor(), "unset clears the tint");
    }

    /** What the GlStateManager mixin does with {@code setActiveTexture} in single-table mode. */
    private static void unit(int unit) {
        RenderStateTable.current().setActiveTextureUnit(unit);
    }

    private static void combine(int rgb) {
        FacetGllessHint.glTexEnvi(ENV, MODE, COMBINE);
        FacetGllessHint.glTexEnvi(ENV, COMBINE_RGB, rgb);
    }

    private static void unsetBrightness() {
        for (int unit = 2; unit >= 0; unit--) {
            unit(unit);
            combine(MODULATE);
        }
    }
}
