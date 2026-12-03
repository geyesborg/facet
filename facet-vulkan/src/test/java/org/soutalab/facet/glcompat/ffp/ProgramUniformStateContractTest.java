package org.soutalab.facet.glcompat.ffp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class ProgramUniformStateContractTest {

    @Test
    void generationsAreIndependentAcrossGroupsAndPrograms() {
        ProgramUniformState first = new ProgramUniformState();
        ProgramUniformState second = new ProgramUniformState();
        assertTrue(first.needsModelViewUpload(0));
        first.markModelViewUploaded(0);
        assertFalse(first.needsModelViewUpload(0));
        assertTrue(first.needsModelViewUpload(-1));
        assertTrue(first.needsProjectionUpload(0));
        assertTrue(second.needsModelViewUpload(0));

        first.markModelViewUploaded(Integer.MAX_VALUE);
        first.markWeatherParamsUploaded(Integer.MIN_VALUE);
        assertFalse(first.needsModelViewUpload(Integer.MAX_VALUE));
        assertFalse(first.needsWeatherParamsUpload(Integer.MIN_VALUE));
        assertTrue(first.needsModelViewUpload(Integer.MIN_VALUE));
    }

    @Test
    void directValuesUploadOnFirstUseAndWhenAnyComponentChanges() {
        ProgramUniformState state = new ProgramUniformState();

        assertTrue(state.needsLightmapUpload(0, 0));
        state.markLightmapUploaded(0, 0);
        assertFalse(state.needsLightmapUpload(-0.0f, 0));
        assertTrue(state.needsLightmapUpload(1, 0));
        assertTrue(state.needsLightmapUpload(0, 1));

        assertTrue(state.needsLineWidthUpload(0));
        state.markLineWidthUploaded(0);
        assertFalse(state.needsLineWidthUpload(-0.0f));
        assertTrue(state.needsLineWidthUpload(1));
        state.markLineWidthUploaded(Float.NaN);
        assertTrue(state.needsLineWidthUpload(Float.NaN));

        assertTrue(state.needsViewportUpload(0, 0, 0, 0));
        state.markViewportUploaded(0, 0, 0, 0);
        assertFalse(state.needsViewportUpload(0, 0, 0, 0));
        assertTrue(state.needsViewportUpload(1, 0, 0, 0));
        assertTrue(state.needsViewportUpload(0, 1, 0, 0));
        assertTrue(state.needsViewportUpload(0, 0, 1, 0));
        assertTrue(state.needsViewportUpload(0, 0, 0, 1));

        assertTrue(state.needsLineStippleUpload(0));
        state.markLineStippleUploaded(0);
        assertFalse(state.needsLineStippleUpload(0));
        assertTrue(state.needsLineStippleUpload(0x0001FFFF));
    }
}
