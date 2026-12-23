package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.particleCache=false} kill switch documented on
 * {@link ParticleMixin}: the direct property is read first (it was
 * previously searched only inside the {@code -Dfacet.debug.probes} token list,
 * so the documented form never took effect and the particle render
 * fast path could not be turned off), the probes token stays as a
 * fallback, and the value resolves through the shared switch grammar with an
 * on default. Drives the pure helper the static switch initialiser reads
 * through, by reflection because a mixin's {@code @Unique} members must be
 * private (the mixin visibility contract).
 */
class ParticleCacheSwitchContractTest {

    private static boolean particleCacheEnabled(String direct, String probe) throws Exception {
        Method method = ParticleMixin.class
                .getDeclaredMethod("facet$particleCacheEnabled", String.class, String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, direct, probe);
    }

    @Test
    void directOffSpellingsRestoreTheVanillaParticlePath() throws Exception {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(particleCacheEnabled(value, null),
                    "direct '" + value + "' must disable the particle render fast path");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveTheFastPathOn() throws Exception {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(particleCacheEnabled(value, null),
                    "direct '" + value + "' must not disable the particle render fast path");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() throws Exception {
        assertFalse(particleCacheEnabled(null, "false"));
        assertFalse(particleCacheEnabled(null, "0"));
        assertTrue(particleCacheEnabled(null, "true"));
        assertTrue(particleCacheEnabled(null, null));
        assertTrue(particleCacheEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(particleCacheEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
