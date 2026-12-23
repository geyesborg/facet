package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.native.cloudCells=false} switch documented on
 * {@link ForgeCloudCellsMixin}: the direct property is read first (it was
 * previously searched only inside the {@code -Dfacet.debug.probes} token list,
 * so the documented form never took effect and Forge's whole-field cloud
 * mesh could not be kept), the probes token stays as a fallback, and the
 * value resolves through the shared switch grammar with an on default. Case
 * folding stays ASCII-only: a long-s spelling of the opt-out stays enabled
 * instead of keeping Forge's mesh because {@code equalsIgnoreCase} folded
 * U+017F to {@code s}. Drives the pure helper the static switch initialiser
 * reads through, by reflection because a mixin's {@code @Unique} members
 * must be private (the mixin visibility contract).
 */
class ForgeCloudCellsSwitchUnicodeFoldContractTest {

    private static boolean cloudCellsEnabled(String direct, String probe) throws Exception {
        Method method = ForgeCloudCellsMixin.class
                .getDeclaredMethod("facet$cloudCellsEnabled", String.class, String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, direct, probe);
    }

    @Test
    void directOffSpellingsKeepForgesMesh() throws Exception {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(cloudCellsEnabled(value, null),
                    "direct '" + value + "' must keep Forge's whole-field cloud mesh");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveCloudCellsOn() throws Exception {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe", "FAL\u017fE"}) {
            assertTrue(cloudCellsEnabled(value, null),
                    "direct '" + value + "' must not keep Forge's whole-field cloud mesh");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() throws Exception {
        assertFalse(cloudCellsEnabled(null, "false"));
        assertFalse(cloudCellsEnabled(null, "0"));
        assertTrue(cloudCellsEnabled(null, "true"));
        assertTrue(cloudCellsEnabled(null, "fal\u017fe"));
        assertTrue(cloudCellsEnabled(null, null));
        assertTrue(cloudCellsEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(cloudCellsEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
