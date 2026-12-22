/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Blank means ASCII whitespace only at the shadow property gates, matching
 * the parsers' asciiTrim: a Unicode-whitespace/FS-GS-RS-US-only system
 * property is a literal invalid value landing on the default, so it blocks
 * the {@code facet.debug.probes} fallback like any other invalid literal
 * instead of falling through to it because {@code String.isBlank} read it
 * as blank. Empty/ASCII-blank still falls through to the probe.
 */
class ShadowPropertyUnicodeBlankContractTest {

    private static final String PROBES = "facet.debug.probes";

    private interface Body {
        void run();
    }

    private static void withProperties(String cache, String interval, Body body) {
        String oldCache = System.getProperty(ShadowMapReuseController.PROPERTY_NAME);
        String oldInterval = System.getProperty(ShadowMapReuseController.UPDATE_INTERVAL_PROPERTY);
        String oldProbes = System.getProperty(PROBES);
        try {
            setOrClear(ShadowMapReuseController.PROPERTY_NAME, cache);
            setOrClear(ShadowMapReuseController.UPDATE_INTERVAL_PROPERTY, interval);
            System.setProperty(PROBES,
                    ShadowMapReuseController.PROPERTY_NAME + "=off,"
                            + ShadowMapReuseController.UPDATE_INTERVAL_PROPERTY + "=5");
            body.run();
        } finally {
            setOrClear(ShadowMapReuseController.PROPERTY_NAME, oldCache);
            setOrClear(ShadowMapReuseController.UPDATE_INTERVAL_PROPERTY, oldInterval);
            setOrClear(PROBES, oldProbes);
        }
    }

    private static void setOrClear(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    @Test
    void unicodeWhitespaceOnlyPropertyBlocksProbeFallback() {
        for (String value : new String[] {"\u2003", "\u3000", "\u001c"}) {
            withProperties(value, value, () -> {
                // literal invalid value: defaults, probe token does not win
                assertTrue(ShadowMapReuseController.isCacheEnabled(), "cache " + (int) value.charAt(0));
                assertEquals(ShadowMapReuseController.DEFAULT_UPDATE_INTERVAL,
                        ShadowMapReuseController.updateInterval(), "interval " + (int) value.charAt(0));
            });
        }
    }

    @Test
    void asciiBlankUnsetAndCanonicalAreUnchanged() {
        // empty and ASCII-blank (VT) still fall through to the probe token
        withProperties("", " \u000b", () -> {
            assertFalse(ShadowMapReuseController.isCacheEnabled());
            assertEquals(5, ShadowMapReuseController.updateInterval());
        });
        withProperties(null, null, () -> {
            assertFalse(ShadowMapReuseController.isCacheEnabled());
            assertEquals(5, ShadowMapReuseController.updateInterval());
        });
        // canonical direct values still win over the probe, junk still blocks it
        withProperties("on", "3", () -> {
            assertTrue(ShadowMapReuseController.isCacheEnabled());
            assertEquals(3, ShadowMapReuseController.updateInterval());
        });
        withProperties("junk", "junk", () -> {
            assertTrue(ShadowMapReuseController.isCacheEnabled());
            assertEquals(ShadowMapReuseController.DEFAULT_UPDATE_INTERVAL,
                    ShadowMapReuseController.updateInterval());
        });
    }
}
