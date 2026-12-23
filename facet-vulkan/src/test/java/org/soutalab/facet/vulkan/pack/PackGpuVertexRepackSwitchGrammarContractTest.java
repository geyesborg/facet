package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GPU vertex repack kill switch ({@code -Dfacet.pack.gpuVertexRepack},
 * default on) resolves in the tree's one boolean grammar: {@code "0"} and
 * ASCII-padded {@code " false "} disable it like the canonical
 * {@code "false"}, while unset, unrecognised, long-s and
 * control/Unicode-padded values stay enabled. Drives the pure helper
 * {@code isEnabledByProperty} reads through.
 */
class PackGpuVertexRepackSwitchGrammarContractTest {

    @Test
    void recognisedOffSpellingsDisableRepack() {
        for (String value : new String[] {"false", "FALSE", "False", "0", " false ", "\t0\r\n"}) {
            assertFalse(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled(value), value);
        }
    }

    @Test
    void onUnsetAndUnrecognisedStayEnabled() {
        for (String value : new String[] {"true", "TRUE", "1", " true ", "", "anything", "yes",
                "off", "2", "fal\u017fe", "FAL\u017fE", "\u0001false", "false\u2003", " false\u00a0"}) {
            assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled(value), value);
        }
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled(null));
    }
}
