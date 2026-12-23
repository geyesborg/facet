package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf-sampler override grammar: the explicit override
 * ({@code facet.debug.perfSampler} probe token, legacy
 * {@code facet.glsmPerfDebug}) resolves through the {@code DebugProps}
 * switch grammar - {@code 1}/{@code true} on, {@code 0}/{@code false} off,
 * surrounding ASCII whitespace ignored, an unrecognised value resolving to
 * the configured state instead of forcing the sampler off. A control or
 * Unicode pad is not switch whitespace and stays unrecognised.
 */
class PerfSamplerOverrideContractTest {

    @Test
    void oneAndAsciiPaddedTrueSwitchTheSamplerOn() {
        assertTrue(PerfSampler.resolveEnabled("1", false));
        assertTrue(PerfSampler.resolveEnabled(" 1 ", false));
        assertTrue(PerfSampler.resolveEnabled(" true ", false));
        assertTrue(PerfSampler.resolveEnabled("\tTRUE\r\n", false));
        assertTrue(PerfSampler.resolveEnabled("true", false));
        assertTrue(PerfSampler.resolveEnabled("TRUE", false));
    }

    @Test
    void zeroAndAsciiPaddedFalseSwitchTheSamplerOff() {
        assertFalse(PerfSampler.resolveEnabled("0", true));
        assertFalse(PerfSampler.resolveEnabled(" 0 ", true));
        assertFalse(PerfSampler.resolveEnabled(" false ", true));
        assertFalse(PerfSampler.resolveEnabled("\u000bFaLsE\f", true));
        assertFalse(PerfSampler.resolveEnabled("false", true));
        assertFalse(PerfSampler.resolveEnabled("FaLsE", true));
    }

    @Test
    void unsetOrUnrecognisedResolvesToTheConfiguredState() {
        assertTrue(PerfSampler.resolveEnabled(null, true));
        assertFalse(PerfSampler.resolveEnabled(null, false));
        assertTrue(PerfSampler.resolveEnabled("garbage", true));
        assertFalse(PerfSampler.resolveEnabled("garbage", false));
        assertTrue(PerfSampler.resolveEnabled("", true));
        assertFalse(PerfSampler.resolveEnabled("   ", false));
        assertTrue(PerfSampler.resolveEnabled("yes", true));
        assertFalse(PerfSampler.resolveEnabled("on", false));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        assertFalse(PerfSampler.resolveEnabled("\u001ctrue", false));
        assertTrue(PerfSampler.resolveEnabled("true\u001c", true));
        assertFalse(PerfSampler.resolveEnabled("\u2003true", false));
        assertTrue(PerfSampler.resolveEnabled("true\u00a0", true));
        assertTrue(PerfSampler.resolveEnabled("fal\u017fe", true));
        assertFalse(PerfSampler.resolveEnabled(" \u001ctrue ", false));
    }
}
