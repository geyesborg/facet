package org.soutalab.facet.impl.render;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The sampled refresh clock (perf seat 44 under #1822): the hot accessors
 * run per particle per render pass, per entity visibility test, per
 * particle spawn and per block-entity render, so {@code refreshIfDue()}
 * reads {@code System.nanoTime()} only every
 * {@link FacetRenderSettings#CLOCK_CHECK_EVERY_CALLS} accesses instead of
 * on every call. The once-a-second settings re-read still lands at the
 * first clock read after the interval, applied values stay put across
 * sample windows inside the interval, and {@code invalidate()} still
 * forces the very next access to re-read.
 */
class FacetRenderSettingsClockSampleContractTest {

    private static int callsSinceClockCheck() throws Exception {
        Field field = FacetRenderSettings.class.getDeclaredField("callsSinceClockCheck");
        field.setAccessible(true);
        return field.getInt(null);
    }

    @Test
    void hotAccessesCountTowardTheSampleInsteadOfReadingTheClock() throws Exception {
        FacetRenderSettings.apply(null);
        assertEquals(0, callsSinceClockCheck(), "an applied snapshot restarts the sample");

        for (int i = 0; i < 10; i++) {
            FacetRenderSettings.particlesEnabled();
        }
        assertEquals(10, callsSinceClockCheck(),
                "accesses inside the sample window count up without a clock read");
    }

    @Test
    void appliedValuesSurviveSampleWindowsInsideTheRefreshInterval() {
        FacetConfig config = new FacetConfig();
        config.elements.drawParticles = false;
        config.elements.drawBlockEntities = false;
        FacetRenderSettings.apply(config);

        for (int i = 0; i < FacetRenderSettings.CLOCK_CHECK_EVERY_CALLS * 3; i++) {
            assertFalse(FacetRenderSettings.particlesEnabled(),
                    "a clock read inside the one-second interval must not re-read the settings");
            assertFalse(FacetRenderSettings.blockEntitiesEnabled());
        }
    }

    @Test
    void invalidateForcesTheNextAccessPastTheSample() throws Exception {
        FacetRenderSettings.apply(null);
        FacetRenderSettings.particlesEnabled();

        FacetRenderSettings.invalidate();
        assertEquals(FacetRenderSettings.CLOCK_CHECK_EVERY_CALLS, callsSinceClockCheck(),
                "invalidate arms the sample so the next access cannot skip the clock");

        FacetRenderSettings.particlesEnabled();
        assertEquals(0, callsSinceClockCheck(),
                "the access after invalidate took the clock read and restarted the sample");
    }
}
