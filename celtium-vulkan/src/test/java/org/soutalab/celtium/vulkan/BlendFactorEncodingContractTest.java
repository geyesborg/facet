package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.celtium.vulkan.lane2.Lane2ImmediateState;

/**
 * The blend factor encoding contract (seam census C-13 family): {@link NativeRasterState}'s
 * blend fields are read as GL enums by every consumer - the {@code GL_BLEND_SRC_RGB} query
 * answers the field raw, the pack snapshot defaults are GL values, and both blend
 * translators switch on GL's values - so the identifiers and the household defaults must
 * carry GL's own values. They used to be an internal ordinal numbering (SRC_ALPHA as 2),
 * which no translator knows: until a caller set a blend function, the converter tracker's
 * switch fell to its default factor and the recorder's translator answered -1.
 */
final class BlendFactorEncodingContractTest {

    @Test
    void blendFactorConstantsCarryGlEnumValues() {
        assertEquals(0, Lane2ImmediateState.BLEND_ZERO, "GL_ZERO");
        assertEquals(1, Lane2ImmediateState.BLEND_ONE, "GL_ONE");
        assertEquals(0x0300, Lane2ImmediateState.BLEND_SRC_COLOR, "GL_SRC_COLOR");
        assertEquals(0x0301, Lane2ImmediateState.BLEND_ONE_MINUS_SRC_COLOR, "GL_ONE_MINUS_SRC_COLOR");
        assertEquals(0x0302, Lane2ImmediateState.BLEND_SRC_ALPHA, "GL_SRC_ALPHA");
        assertEquals(0x0303, Lane2ImmediateState.BLEND_ONE_MINUS_SRC_ALPHA, "GL_ONE_MINUS_SRC_ALPHA");
        assertEquals(0x0304, Lane2ImmediateState.BLEND_DST_ALPHA, "GL_DST_ALPHA");
        assertEquals(0x0305, Lane2ImmediateState.BLEND_ONE_MINUS_DST_ALPHA, "GL_ONE_MINUS_DST_ALPHA");
        assertEquals(0x0306, Lane2ImmediateState.BLEND_DST_COLOR, "GL_DST_COLOR");
        assertEquals(0x0307, Lane2ImmediateState.BLEND_ONE_MINUS_DST_COLOR, "GL_ONE_MINUS_DST_COLOR");
    }

    @Test
    void freshRasterStateDefaultsAreTheGlEnumsTheyName() {
        NativeRasterState fresh = new NativeRasterState();
        assertEquals(0x0302, fresh.blendSrcRgb(), "the household default is GL_SRC_ALPHA itself");
        assertEquals(0x0303, fresh.blendDstRgb(), "the household default is GL_ONE_MINUS_SRC_ALPHA itself");
        assertEquals(1, fresh.blendSrcAlpha(), "the household default is GL_ONE itself");
        assertEquals(0x0303, fresh.blendDstAlpha(), "the household default is GL_ONE_MINUS_SRC_ALPHA itself");
        assertEquals(0x8006, fresh.blendEquationRgb(), "the household default is GL_FUNC_ADD itself");
        assertEquals(0x8006, fresh.blendEquationAlpha(), "the household default is GL_FUNC_ADD itself");
    }

    @Test
    void recorderTranslatorKnowsTheHouseholdDefaults() {
        NativeRasterState fresh = new NativeRasterState();
        assertEquals(VK10.VK_BLEND_FACTOR_SRC_ALPHA,
                Lane2ImmediateRecorder.glBlendFactorToVk(fresh.blendSrcRgb()),
                "the seeded default must translate to the factor it names, not the -1 fallthrough");
        assertEquals(VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                Lane2ImmediateRecorder.glBlendFactorToVk(fresh.blendDstRgb()));
        assertEquals(VK10.VK_BLEND_FACTOR_ONE,
                Lane2ImmediateRecorder.glBlendFactorToVk(fresh.blendSrcAlpha()));
        assertEquals(VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                Lane2ImmediateRecorder.glBlendFactorToVk(fresh.blendDstAlpha()));
    }
}
