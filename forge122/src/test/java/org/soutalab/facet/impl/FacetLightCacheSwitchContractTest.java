package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.entityLightCache=false} kill switch documented on
 * {@link FacetLightCache}: the direct property is read first (it was previously searched
 * only inside the {@code -Dfacet.debug.probes} token list, so the documented form never
 * took effect), the probes token stays as a fallback, and the value resolves through the
 * shared switch grammar with an on default. This drives the production parse,
 * {@link FacetLightCache#entityLightCacheEnabled(String, String)}.
 */
class FacetLightCacheSwitchContractTest {

    @Test
    void directOffSpellingsDisableTheCache() {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(FacetLightCache.entityLightCacheEnabled(value, null),
                    "direct '" + value + "' must disable the light cache");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveTheCacheOn() {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(FacetLightCache.entityLightCacheEnabled(value, null),
                    "direct '" + value + "' must not disable the light cache");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() {
        assertFalse(FacetLightCache.entityLightCacheEnabled(null, "false"));
        assertFalse(FacetLightCache.entityLightCacheEnabled(null, "0"));
        assertTrue(FacetLightCache.entityLightCacheEnabled(null, "true"));
        assertTrue(FacetLightCache.entityLightCacheEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(FacetLightCache.entityLightCacheEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
