package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the SPIR-V disk-cache
 * opt-out stays enabled, instead of disabling the cache because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}.
 */
class SpirvDiskCacheSwitchUnicodeFoldContractTest {

    private String previous;

    @BeforeEach
    void saveProperty() {
        this.previous = System.getProperty("facet.spirvCache.enabled");
    }

    @AfterEach
    void restoreProperty() {
        if (this.previous == null) {
            System.clearProperty("facet.spirvCache.enabled");
        } else {
            System.setProperty("facet.spirvCache.enabled", this.previous);
        }
    }

    @Test
    void longSSpellingStaysEnabled() {
        System.setProperty("facet.spirvCache.enabled", "fal\u017fe");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "FAL\u017fE");
        assertTrue(SpirvDiskCache.enabled());
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        System.setProperty("facet.spirvCache.enabled", "false");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "FALSE");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "False");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "true");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "anything");
        assertTrue(SpirvDiskCache.enabled());
        System.clearProperty("facet.spirvCache.enabled");
        assertTrue(SpirvDiskCache.enabled());
    }
}
