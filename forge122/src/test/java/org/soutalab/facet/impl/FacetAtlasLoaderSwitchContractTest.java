package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.parallelAtlas=false} kill switch documented on {@link FacetAtlasLoader}:
 * the direct property is read first (it was previously searched only inside the
 * {@code -Dfacet.debug.probes} token list, so the documented form never took effect), the
 * probes token stays as a fallback, and the value resolves through the shared switch
 * grammar with an on default. This drives the production parse,
 * {@link FacetAtlasLoader#parallelAtlasEnabled(String, String)}.
 */
class FacetAtlasLoaderSwitchContractTest {

    @Test
    void directOffSpellingsDisableParallelLoading() {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(FacetAtlasLoader.parallelAtlasEnabled(value, null),
                    "direct '" + value + "' must disable parallel atlas loading");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveParallelLoadingOn() {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(FacetAtlasLoader.parallelAtlasEnabled(value, null),
                    "direct '" + value + "' must not disable parallel atlas loading");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() {
        assertFalse(FacetAtlasLoader.parallelAtlasEnabled(null, "false"));
        assertFalse(FacetAtlasLoader.parallelAtlasEnabled(null, "0"));
        assertTrue(FacetAtlasLoader.parallelAtlasEnabled(null, "true"));
        assertTrue(FacetAtlasLoader.parallelAtlasEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(FacetAtlasLoader.parallelAtlasEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
