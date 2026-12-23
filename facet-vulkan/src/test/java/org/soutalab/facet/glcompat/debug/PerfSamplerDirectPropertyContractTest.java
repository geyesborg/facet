package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf-sampler direct-property route: {@code facet.debug.perfSampler} is
 * registered as a direct property but was read only as a
 * {@code facet.debug.probes} token, so {@code -Dfacet.debug.perfSampler=true}
 * never enabled the sampler and {@code =false} could not override a legacy
 * {@code facet.glsmPerfDebug=true}. A non-blank direct value now wins, an
 * ASCII-blank direct value falls through to the probe token and then the
 * legacy value, and probe-only and legacy configurations select exactly as
 * before. A control or Unicode pad is not switch whitespace: such a direct
 * value still wins over the probe token and stays unrecognised, resolving
 * to the configured state.
 */
class PerfSamplerDirectPropertyContractTest {

    private static boolean enabled(String direct, String probe, String legacy,
            boolean configured) {
        return PerfSampler.resolveEnabled(
            PerfSampler.selectOverride(direct, probe, legacy), configured);
    }

    @Test
    void directTrueEnablesAndDirectFalseOverridesLegacyAndProbeOn() {
        assertTrue(enabled("true", null, null, false));
        assertTrue(enabled("1", "false", "false", false));
        assertTrue(enabled(" true ", null, null, false));
        assertFalse(enabled("false", null, "true", true));
        assertFalse(enabled("0", "true", "true", true));
        assertFalse(enabled(" false ", "1", "true", true));
    }

    @Test
    void unsetOrAsciiBlankDirectFallsThroughToProbeThenLegacy() {
        assertTrue(enabled(null, "true", "false", false));
        assertFalse(enabled(null, "false", "true", true));
        assertTrue(enabled("", "1", null, false));
        assertTrue(enabled("  \t\r\n", "true", null, false));
        assertTrue(enabled(null, null, "true", false));
        assertFalse(enabled("   ", null, "false", true));
        assertTrue(enabled("", "garbage", "true", true));
    }

    @Test
    void unrecognisedDirectWinsOverProbeAndResolvesToConfigured() {
        assertEquals("garbage", PerfSampler.selectOverride("garbage", "false", "false"));
        assertTrue(enabled("garbage", "false", "false", true));
        assertFalse(enabled("yes", "true", "true", false));
        assertFalse(enabled("\u001ctrue", "true", "true", false));
        assertTrue(enabled("true\u00a0", "false", "false", true));
        assertTrue(enabled("fal\u017fe", "false", "false", true));
    }

    @Test
    void probeOnlySelectionMatchesTheTwoArgumentSeam() {
        String[] probes = {null, "", "true", "1", " false ", "garbage", "\u2003true"};
        String[] legacies = {null, "", "true", "false", "garbage"};
        for (String probe : probes) {
            for (String legacy : legacies) {
                assertEquals(
                    PerfSampler.selectOverride(probe, legacy),
                    PerfSampler.selectOverride(null, probe, legacy));
                assertEquals(
                    PerfSampler.selectOverride(probe, legacy),
                    PerfSampler.selectOverride("  ", probe, legacy));
            }
        }
    }
}
