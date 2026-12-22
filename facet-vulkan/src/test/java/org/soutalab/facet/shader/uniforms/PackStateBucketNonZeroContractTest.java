package org.soutalab.facet.shader.uniforms;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackStateBucketNonZeroContractTest {

    @Test
    void negativeAndNaNWeatherAreLiveNotFoldableZero() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = -0.5f;
        state.wetness = -1.0f;
        state.thunderStrength = Float.NaN;
        int bucket = PackStateBucket.of(state);
        assertEquals(PackStateBucket.RAIN | PackStateBucket.WETNESS | PackStateBucket.THUNDER, bucket);
        assertFalse(PackStateBucket.zeroFoldFields(bucket).contains("rainStrength"));
        assertFalse(PackStateBucket.zeroFoldFields(bucket).contains("wetness"));
        assertFalse(PackStateBucket.zeroFoldFields(bucket).contains("thunderStrength"));
    }

    @Test
    void exactZeroStillFoldsAndPositiveStillLive() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = -0.0f;
        assertEquals(PackStateBucket.CLEAR, PackStateBucket.of(state));
        assertTrue(PackStateBucket.zeroFoldFields(PackStateBucket.CLEAR).contains("rainStrength"));
        state.rainStrength = 0.5f;
        state.darknessLightFactor = Float.NaN;
        assertEquals(PackStateBucket.RAIN | PackStateBucket.DARKNESS, PackStateBucket.of(state));
    }
}
