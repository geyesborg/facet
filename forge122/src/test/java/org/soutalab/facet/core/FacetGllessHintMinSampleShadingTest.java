package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.GlsmIndexedRasterState;

/**
 * Transformer-routed {@code glMinSampleShading} converges on the GLSM seat,
 * the one authority for both records. The hint used to pre-check the
 * indexed record and drop a NaN (or an infinity) silently before the seat
 * could record {@code GL_INVALID_VALUE} or clamp, so a raw caller saw
 * {@code GL_NO_ERROR} for a refused rate.
 */
class FacetGllessHintMinSampleShadingTest {

    private static final int GL_NO_ERROR = 0x0000;
    private static final int GL_INVALID_VALUE = 0x0501;

    @Test
    void hintRouteRefusesNanAndClampsInfinityInBothRecords() {
        float savedValue = GLStateManager.ctx().minSampleShadingValue;
        float savedIndexedValue = GlsmIndexedRasterState.current().minSampleShading();
        int savedGeneration = GLStateManager.ctx().batchStateGeneration;
        try {
            FacetGllessHint.glMinSampleShading(0.25f);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a valid hint write records no error");
            assertEquals(0.25f, GLStateManager.ctx().minSampleShadingValue,
                    "a valid hint write lands in the GLSM query seat");
            assertEquals(0.25f, GlsmIndexedRasterState.current().minSampleShading(),
                    "a valid hint write lands in the indexed record");

            int generation = GLStateManager.ctx().batchStateGeneration;
            FacetGllessHint.glMinSampleShading(Float.NaN);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a hint NaN records GL_INVALID_VALUE instead of dropping silently");
            assertEquals(0.25f, GLStateManager.ctx().minSampleShadingValue,
                    "a refused hint NaN keeps the GLSM query seat");
            assertEquals(0.25f, GlsmIndexedRasterState.current().minSampleShading(),
                    "a refused hint NaN keeps the indexed record");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused hint NaN must not bump the batch generation");

            FacetGllessHint.glMinSampleShading(Float.POSITIVE_INFINITY);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a hint +Infinity clamps, it does not error");
            assertEquals(1.0f, GLStateManager.ctx().minSampleShadingValue,
                    "a hint +Infinity clamps to 1 in the GLSM query seat");
            assertEquals(1.0f, GlsmIndexedRasterState.current().minSampleShading(),
                    "a hint +Infinity clamps to 1 in the indexed record");

            FacetGllessHint.glMinSampleShading(Float.NEGATIVE_INFINITY);
            assertEquals(0.0f, GLStateManager.ctx().minSampleShadingValue,
                    "a hint -Infinity clamps to 0 in the GLSM query seat");
            assertEquals(0.0f, GlsmIndexedRasterState.current().minSampleShading(),
                    "a hint -Infinity clamps to 0 in the indexed record");
        } finally {
            GLStateManager.ctx().minSampleShadingValue = savedValue;
            GlsmIndexedRasterState.current().minSampleShading(savedIndexedValue);
            GLStateManager.ctx().batchStateGeneration = savedGeneration;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
