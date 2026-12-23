package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.droppedItemRange=false} kill switch documented on
 * {@link EntityItemRangeMixin}: the direct property is read first (it was
 * previously searched only inside the {@code -Dfacet.debug.probes} token list,
 * so the documented form never took effect and the widened 32-block
 * dropped-item range could not be turned off), the probes token stays as a
 * fallback, and the value resolves through the shared switch grammar with an
 * on default. Drives the pure helper the static switch initialiser reads
 * through, by reflection because a mixin's {@code @Unique} members must be
 * private (the mixin visibility contract).
 */
class EntityItemRangeSwitchContractTest {

    private static boolean droppedItemRangeEnabled(String direct, String probe) throws Exception {
        Method method = EntityItemRangeMixin.class
                .getDeclaredMethod("facet$droppedItemRangeEnabled", String.class, String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, direct, probe);
    }

    @Test
    void directOffSpellingsRestoreTheVanillaRange() throws Exception {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(droppedItemRangeEnabled(value, null),
                    "direct '" + value + "' must disable the widened dropped-item range");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveTheRangeOn() throws Exception {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(droppedItemRangeEnabled(value, null),
                    "direct '" + value + "' must not disable the widened dropped-item range");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() throws Exception {
        assertFalse(droppedItemRangeEnabled(null, "false"));
        assertFalse(droppedItemRangeEnabled(null, "0"));
        assertTrue(droppedItemRangeEnabled(null, "true"));
        assertTrue(droppedItemRangeEnabled(null, null));
        assertTrue(droppedItemRangeEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(droppedItemRangeEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
