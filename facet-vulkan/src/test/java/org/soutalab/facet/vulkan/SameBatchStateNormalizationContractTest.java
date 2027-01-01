package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: the batch state key compared four fields no draw could read in the
 * gated-off case - a disabled scissor's box, a disabled polygon offset's
 * factor/units, blend constants neither group's factors name, and a line
 * width neither group draws lines at - so dead values interned distinct
 * states and split MDI runs at every state change. These cases pin the
 * normalization and its boundary: gated-off values share, live values still
 * split, and an unknown blend state keeps the exact comparison.
 */
class SameBatchStateNormalizationContractTest {

    @Test
    void disabledScissorBoxDoesNotSplit() {
        ImmediateGroup a = group(0L, new int[16]);
        ImmediateGroup b = group(0L, new int[16]);
        a.scissorBox = new int[]{0, 0, 100, 100};
        b.scissorBox = new int[]{40, 40, 10, 10};
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "a disabled scissor's box is never issued, so it does not split the key");

        a.scissorEnabled = true;
        b.scissorEnabled = true;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "an enabled scissor's box still splits");
        b.scissorBox = new int[]{0, 0, 100, 100};
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "equal enabled boxes share");
        b.scissorEnabled = false;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "the enable itself still splits");
    }

    @Test
    void disabledPolygonOffsetValuesDoNotSplit() {
        ImmediateGroup a = group(0L, new int[16]);
        ImmediateGroup b = group(0L, new int[16]);
        a.polygonOffsetFactor = 1.0f;
        a.polygonOffsetUnits = 2.0f;
        b.polygonOffsetFactor = -3.0f;
        b.polygonOffsetUnits = 0.5f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "a disabled offset issues zero bias, so its values do not split the key");

        a.polygonOffsetEnabled = true;
        b.polygonOffsetEnabled = true;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "an enabled offset's values still split");
        b.polygonOffsetFactor = 1.0f;
        b.polygonOffsetUnits = 2.0f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "equal enabled offsets share");
    }

    @Test
    void unreadBlendConstantsDoNotSplit() {
        // Blend off: the constants cannot reach the draw whatever the factors say.
        ImmediateGroup a = group(0L, blendState(false, VK10.VK_BLEND_FACTOR_CONSTANT_COLOR));
        ImmediateGroup b = group(0L, blendState(false, VK10.VK_BLEND_FACTOR_CONSTANT_COLOR));
        b.blendColorR = 0.5f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "blend off, a moved colour does not split the key");

        // Blend on with ordinary factors: same verdict.
        a = group(0L, blendState(true, VK10.VK_BLEND_FACTOR_SRC_ALPHA));
        b = group(0L, blendState(true, VK10.VK_BLEND_FACTOR_SRC_ALPHA));
        b.blendColorA = 0.5f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "no constant factor, a moved colour does not split the key");
    }

    @Test
    void readBlendConstantsStillSplit() {
        ImmediateGroup a = group(0L, blendState(true, VK10.VK_BLEND_FACTOR_CONSTANT_COLOR));
        ImmediateGroup b = group(0L, blendState(true, VK10.VK_BLEND_FACTOR_SRC_ALPHA));
        b.blendColorR = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "one group blending against the constant must not share a donor's colour");
        b.blendColorR = 0.0f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "equal colours share even when one side reads them");

        // An unknown state keeps the exact comparison rather than guessing.
        ImmediateGroup unknown = group(0L, null);
        unknown.blendColorR = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, unknown),
                "a missing state array compares the colour exactly");
        ImmediateGroup shortState = group(0L, new int[4]);
        shortState.blendColorR = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, shortState),
                "a short state array compares the colour exactly");
    }

    @Test
    void nonLineWidthDoesNotSplit() {
        ImmediateGroup a = group(0L, new int[16]);
        ImmediateGroup b = group(0L, new int[16]);
        a.lineWidth = 1.0f;
        b.lineWidth = 3.0f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "neither group draws lines, so the width does not split the key");

        ImmediateGroup line = group(Lane2ImmediateRecorder.LINE_KEY_BIT, new int[16]);
        line.lineWidth = 3.0f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, line),
                "a line group must not share a key interned at another width");
        line.lineWidth = 1.0f;
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, line),
                "equal widths share across the line boundary");

        ImmediateGroup lineMode = group(0L, new int[16]);
        lineMode.drawMode = GL11.GL_LINES;
        lineMode.lineWidth = 3.0f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, lineMode),
                "a GL_LINES draw mode compares its width even without the key bit");
    }

    @Test
    void ungatedFieldsStillSplit() {
        ImmediateGroup a = group(0L, new int[16]);
        ImmediateGroup b = group(0L, new int[16]);
        b.viewportValues = new int[]{0, 0, 800, 600};
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "the viewport is ungated and still splits");
        b.viewportValues = null;
        b.depthRangeFar = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "the depth range is ungated and still splits");
    }

    private static int[] blendState(boolean blendEnabled, int srcFactor) {
        int[] state = new int[16];
        state[0] = blendEnabled ? 1 : 0;
        state[1] = srcFactor;
        state[2] = VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        state[9] = VK10.VK_BLEND_FACTOR_ONE;
        state[10] = VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        return state;
    }

    private static ImmediateGroup group(long stateKey, int[] state) {
        return ImmediateGroup.obtain(null, new float[16], new float[16],
                VulkanImmediateFormats.POSITION_COLOR, 0, stateKey, state, 0L);
    }
}
