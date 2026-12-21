package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The q-facet-v040-0920 feed guard: {@link ImmediateFogState#parametersFed()} separates a fog the
 * game actually parameterised from the owner's own initial tuple riding an enabled latch (the
 * tuple the q-0919 capture measured saturating the terrain fog factor to black). The enable
 * toggle alone must not count as a parameter feed; any parameter or colour write must.
 */
class ImmediateFogStateParametersFedTest {

    private static ImmediateFogState fresh() {
        return new ImmediateFogState(NativeRasterState.current());
    }

    @Test
    void freshStateHasNoParameterFeed() {
        assertFalse(fresh().parametersFed());
    }

    @Test
    void enableToggleAloneIsNotAParameterFeed() {
        ImmediateFogState state = fresh();
        state.enabled(true);
        state.enabled(false);
        assertFalse(state.parametersFed());
    }

    @Test
    void parameterWriteIsAParameterFeed() {
        ImmediateFogState state = fresh();
        state.parameter(0x0B63, 12.0f);
        assertTrue(state.parametersFed());
    }

    @Test
    void mirroredTableWriteThroughIsNotAParameterFeed() {
        // q-facet-v040-0924: the table write-through republishes its whole record - the initial
        // tuple included - on an enable toggle alone. That must not feed the guard.
        ImmediateFogState state = fresh();
        state.parameterMirrored(0x0B65, 2048);
        state.parameterMirrored(0x0B62, 1.0f);
        state.parameterMirrored(0x0B63, 0.0f);
        state.parameterMirrored(0x0B64, 1.0f);
        state.colorMirrored(0.0f, 0.0f, 0.0f, 1.0f);
        assertFalse(state.parametersFed());
        assertTrue(state.mirrorParamArrivals() == 4 && state.mirrorColorArrivals() == 1);
        assertTrue(state.paramArrivals() == 0 && state.colorArrivals() == 0);
    }

    @Test
    void genuineArrivalsAreCountedWithTheirFirstCaller() {
        ImmediateFogState state = fresh();
        state.parameter(0x0B63, 12.0f);
        state.color(0.5f, 0.7f, 1.0f, 1.0f);
        assertTrue(state.paramArrivals() == 1 && state.colorArrivals() == 1);
        assertTrue(state.firstParamCaller() != null
                && state.firstParamCaller().contains("ImmediateFogStateParametersFedTest"));
        assertTrue(state.firstColorCaller() != null
                && state.firstColorCaller().contains("ImmediateFogStateParametersFedTest"));
    }

    @Test
    void colourWriteIsAParameterFeed() {
        ImmediateFogState state = fresh();
        state.color(0.5f, 0.7f, 1.0f, 1.0f);
        assertTrue(state.parametersFed());
    }

    @Test
    void unknownPnameIsNotAParameterFeedAndMutatesNothing() {
        // GL_FOG_INDEX (0x0B61) is a real GL pname Facet does not store; garbage pnames likewise.
        // Either used to flip parametersFed with zero parameters stored, defeating the guard.
        ImmediateFogState state = fresh();
        state.parameter(0x0B61, 1.0f);
        state.parameter(0x7FFFFFFF, 1.0f);
        assertFalse(state.parametersFed());
        assertEquals(0, state.paramArrivals());
        assertEquals(2048, state.glMode());
        assertEquals(1.0f, state.getFogDensity());
        assertEquals(0.0f, state.getFogStart());
        assertEquals(1.0f, state.getFogEnd());
        assertFalse(state.radialRequested());
    }

    @Test
    void invalidModeDensityAndDistanceModeAreRefusedWithoutMutation() {
        ImmediateFogState state = fresh();
        state.parameter(0x0B65, 0.0f);
        state.parameter(0x0B65, 12345.0f);
        state.parameter(0x0B65, Float.NaN);
        state.parameter(0x0B62, -1.0f);
        state.parameter(0x0B62, Float.NaN);
        state.parameter(0x0B62, Float.POSITIVE_INFINITY);
        state.parameter(0x855A, 0.0f);
        state.parameter(0x855A, 0x855D);
        assertFalse(state.parametersFed());
        assertEquals(0, state.paramArrivals());
        assertEquals(2048, state.glMode());
        assertEquals(1.0f, state.getFogDensity());
        assertFalse(state.radialRequested());
    }

    @Test
    void invalidParameterAfterValidFeedKeepsStoredValues() {
        ImmediateFogState state = fresh();
        state.parameter(0x0B65, 9729.0f);
        state.parameter(0x0B62, 0.25f);
        state.parameter(0x855A, 0x855B);
        state.parameter(0x0B65, 42.0f);
        state.parameter(0x0B62, -0.5f);
        state.parameter(0x855A, 0.0f);
        assertTrue(state.parametersFed());
        assertEquals(9729, state.glMode());
        assertEquals(0.25f, state.getFogDensity());
        assertTrue(state.radialRequested());
    }

    @Test
    void validModeDensityAndDistanceValuesStillFeedAndStore() {
        ImmediateFogState state = fresh();
        state.parameter(0x0B65, 2049.0f);
        state.parameter(0x0B62, 0.0f);
        state.parameter(0x855A, 0x855C);
        assertTrue(state.parametersFed());
        assertEquals(2049, state.glMode());
        assertEquals(0.0f, state.getFogDensity());
        assertFalse(state.radialRequested());
        state.parameter(0x855A, 0x855B);
        assertTrue(state.radialRequested());
    }
}
