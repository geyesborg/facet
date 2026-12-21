package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero CTM integer key used to land as the
 * plain value through {@code Integer.parseInt}, so
 * {@code weight=+5} installed as 5, {@code randomLoops=+3} as 3
 * and {@code minHeight=-0} as an explicit 0 even though the
 * grammar writes plain digits with {@code -} only before a
 * non-zero value and a garbled value already refuses the rule
 * whole. Canonical, leading-zero and negative values are
 * unchanged.
 */
class CtmPlusSignedIntegerKeysContractTest {

    private static McPatcherProperties props(String body) {
        return McPatcherProperties.parse("method=fixed\ntiles=0\n" + body);
    }

    @Test
    void plusSignedAndSignedZeroIntegerKeysRefuseWhole() {
        for (String key : new String[] {"width", "height", "tintIndex", "weight"}) {
            for (String value : new String[] {"+5", "+0", "-0", "-00"}) {
                assertNotNull(CtmRule.garbledKnownKey(props(key + "=" + value + "\n")),
                        key + "=" + value);
            }
        }
        for (String value : new String[] {"+3", "+0", "-0", "-00"}) {
            assertTrue(CtmRule.randomLoopsInvalid(props("randomLoops=" + value + "\n")), value);
        }
        for (String key : new String[] {"minHeight", "maxHeight"}) {
            for (String value : new String[] {"+5", "-0"}) {
                assertTrue(CtmRule.legacyHeightBoundUnparseable(
                        props(key + "=" + value + "\n")), key + "=" + value);
            }
        }
        assertEquals(0, CtmRule.parse(props("weight=+5\n"), "test").weight());
        assertEquals(0, CtmRule.parse(props("randomLoops=+3\n"), "test").randomLoops());
        assertEquals(Integer.MIN_VALUE,
                CtmRule.parse(props("minHeight=-0\n"), "test").minHeight());
    }

    @Test
    void plainAndNeighbourIntegerKeysAreUnchanged() {
        for (String key : new String[] {"width", "height", "tintIndex", "weight"}) {
            for (String value : new String[] {"5", "005", "0", "-5"}) {
                assertNull(CtmRule.garbledKnownKey(props(key + "=" + value + "\n")),
                        key + "=" + value);
            }
            assertNotNull(CtmRule.garbledKnownKey(props(key + "=garbage\n")), key);
        }
        assertFalse(CtmRule.randomLoopsInvalid(props("randomLoops=3\n")));
        assertFalse(CtmRule.randomLoopsInvalid(props("randomLoops=0\n")));
        assertTrue(CtmRule.randomLoopsInvalid(props("randomLoops=-1\n")));
        assertFalse(CtmRule.legacyHeightBoundUnparseable(props("minHeight=-5\n")));
        assertFalse(CtmRule.legacyHeightBoundUnparseable(props("maxHeight=64\n")));
        assertEquals(5, CtmRule.parse(props("weight=005\n"), "test").weight());
        assertEquals(-5, CtmRule.parse(props("weight=-5\n"), "test").weight());
        assertEquals(3, CtmRule.parse(props("randomLoops=3\n"), "test").randomLoops());
        assertEquals(-5, CtmRule.parse(props("minHeight=-5\n"), "test").minHeight());
    }
}
