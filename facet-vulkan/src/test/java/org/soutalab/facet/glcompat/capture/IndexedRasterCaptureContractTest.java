package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FramebufferViewportState;
import org.soutalab.facet.vulkan.GlsmIndexedRasterState;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * q-1182: glViewportIndexedf / glScissorIndexed / glDepthRangeIndexed /
 * glSampleMaski / glMinSampleShading had no seat on any route (census
 * Q1179-INDEXED-VIEWPORT-CENSUS-E83), so the calls vanished. Index 0 takes the
 * scalar seat; a higher index must not move it.
 */
class IndexedRasterCaptureContractTest {

    private static final int GL_SAMPLE_MASK_VALUE = 0x8E52;

    @Test
    void indexedRasterStateKeepsIndexAndSparesScalarSeat() {
        FramebufferViewportState viewport = FramebufferViewportState.current();
        int[] before = {viewport.x(), viewport.y(), viewport.width(), viewport.height()};
        GlsmIndexedRasterState state = GlsmIndexedRasterState.current();
        try {
            DirectGlCaptureEntry.viewportIndexed(0, 0f, 0f, 800f, 600f);
            assertEquals(800, viewport.width(), "index 0 takes the scalar viewport seat");
            DirectGlCaptureEntry.viewportIndexed(1, 10f, 20f, 100f, 50f);
            assertEquals(800, viewport.width(), "index 1 must not move the scalar seat");
            assertArrayEquals(new float[]{10f, 20f, 100f, 50f}, state.viewport(1));

            DirectGlCaptureEntry.scissorIndexed(2, 1, 2, 3, 4);
            assertArrayEquals(new int[]{1, 2, 3, 4}, state.scissor(2));

            DirectGlCaptureEntry.depthRangeIndexed(1, 0.25D, 0.75D);
            assertArrayEquals(new double[]{0.25D, 0.75D}, state.depthRange(1));
            assertArrayEquals(new double[]{0.0D, 1.0D}, state.depthRange(7),
                    "unset index answers the GL default");

            state.sampleMaski(0, 0x5);
            assertEquals(0x5, DirectGlCaptureEntry.getIntegerIndexed(GL_SAMPLE_MASK_VALUE, 0));
            assertEquals(~0, DirectGlCaptureEntry.getIntegerIndexed(GL_SAMPLE_MASK_VALUE, 3),
                    "unset index answers all-ones");

            state.minSampleShading(0.5f);
            assertEquals(0.5f, state.minSampleShading());
        } finally {
            viewport.set(before[0], before[1], before[2], before[3]);
            state.sampleMaski(0, ~0);
            state.minSampleShading(0f);
        }
    }
}
