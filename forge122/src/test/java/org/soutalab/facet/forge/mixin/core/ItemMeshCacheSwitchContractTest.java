package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.itemMeshCache=false} kill switch documented on
 * {@link RenderItemMixin}: the direct property is read first (it was
 * previously searched only inside the {@code -Dfacet.debug.probes} token list,
 * so the documented form never took effect and the item mesh cache
 * interception could not be turned off for a control leg), the probes token
 * stays as a fallback, and the value resolves through the shared switch
 * grammar with an on default. Drives the pure helper the static switch
 * initialiser reads through, by reflection because a mixin's {@code @Unique}
 * members must be private (the mixin visibility contract).
 */
class ItemMeshCacheSwitchContractTest {

    private static boolean itemMeshCacheEnabled(String direct, String probe) throws Exception {
        Method method = RenderItemMixin.class
                .getDeclaredMethod("facet$itemMeshCacheEnabled", String.class, String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, direct, probe);
    }

    @Test
    void directOffSpellingsRestoreTheUncachedItemPath() throws Exception {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(itemMeshCacheEnabled(value, null),
                    "direct '" + value + "' must disable the item mesh cache");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveTheCacheOn() throws Exception {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(itemMeshCacheEnabled(value, null),
                    "direct '" + value + "' must not disable the item mesh cache");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() throws Exception {
        assertFalse(itemMeshCacheEnabled(null, "false"));
        assertFalse(itemMeshCacheEnabled(null, "0"));
        assertTrue(itemMeshCacheEnabled(null, "true"));
        assertTrue(itemMeshCacheEnabled(null, null));
        assertTrue(itemMeshCacheEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(itemMeshCacheEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
