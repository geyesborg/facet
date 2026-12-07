package org.soutalab.facet.shader.uniforms;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bucket-key derivation and per-bucket fold-field selection for
 * {@link PackStateBucket} (q-facet-v040-0460).
 */
class PackStateBucketTest {

    @Test
    void defaultStateIsClearAndFoldsEveryField() {
        ShaderFrameState state = new ShaderFrameState();
        assertEquals(PackStateBucket.CLEAR, PackStateBucket.of(state));
        assertEquals(Set.of("rainStrength", "wetness", "thunderStrength", "isEyeInWater",
                        "nightVision", "blindness", "darknessFactor", "darknessLightFactor"),
                PackStateBucket.zeroFoldFields(PackStateBucket.CLEAR));
    }

    @Test
    void rainKeepsRainStrengthLiveAndFoldsTheRest() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = 0.7f;
        int bucket = PackStateBucket.of(state);
        assertEquals(PackStateBucket.RAIN, bucket);
        Set<String> zero = PackStateBucket.zeroFoldFields(bucket);
        assertFalse(zero.contains("rainStrength"), "live field must never fold");
        assertEquals(7, zero.size());
        assertTrue(zero.contains("wetness"));
        assertTrue(zero.contains("isEyeInWater"));
    }

    @Test
    void submergedSetsOnlyTheWaterBit() {
        ShaderFrameState state = new ShaderFrameState();
        state.isEyeInWater = 1;
        assertEquals(PackStateBucket.EYE_IN_WATER, PackStateBucket.of(state));
        assertFalse(PackStateBucket.zeroFoldFields(PackStateBucket.EYE_IN_WATER)
                .contains("isEyeInWater"));
    }

    @Test
    void darknessBitCoversBothDarknessFields() {
        ShaderFrameState byFactor = new ShaderFrameState();
        byFactor.darknessFactor = 0.3f;
        assertEquals(PackStateBucket.DARKNESS, PackStateBucket.of(byFactor));

        ShaderFrameState byLightFactor = new ShaderFrameState();
        byLightFactor.darknessLightFactor = 0.3f;
        assertEquals(PackStateBucket.DARKNESS, PackStateBucket.of(byLightFactor));

        Set<String> zero = PackStateBucket.zeroFoldFields(PackStateBucket.DARKNESS);
        assertFalse(zero.contains("darknessFactor"));
        assertFalse(zero.contains("darknessLightFactor"));
    }

    @Test
    void fullyLiveBucketFoldsNothing() {
        assertTrue(PackStateBucket.zeroFoldFields(PackStateBucket.ALL).isEmpty());
    }

    @Test
    void combinedStateSetsIndependentBits() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = 1.0f;
        state.wetness = 0.5f;
        state.nightVision = 1.0f;
        assertEquals(PackStateBucket.RAIN | PackStateBucket.WETNESS | PackStateBucket.NIGHT_VISION,
                PackStateBucket.of(state));
    }
}
