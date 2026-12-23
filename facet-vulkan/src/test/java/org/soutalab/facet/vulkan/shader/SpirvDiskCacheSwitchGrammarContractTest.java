package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The SPIR-V disk-cache switch resolves through {@code DebugProps}, the
 * tree's one boolean {@code -D} parse: {@code 0} and an ASCII-padded
 * {@code " false "} switch the cache off like exact {@code false}, while
 * an unset or unrecognised value stays enabled.
 */
class SpirvDiskCacheSwitchGrammarContractTest {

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
    void zeroAndPaddedFalseSwitchTheCacheOff() {
        System.setProperty("facet.spirvCache.enabled", "0");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", " false ");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "\tFALSE\n");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", " 0 ");
        assertFalse(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "false");
        assertFalse(SpirvDiskCache.enabled());
    }

    @Test
    void onUnsetAndUnrecognisedStayEnabled() {
        System.setProperty("facet.spirvCache.enabled", "1");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", " true ");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "anything");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "fal\u017fe");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", (char) 1 + "false");
        assertTrue(SpirvDiskCache.enabled());
        System.setProperty("facet.spirvCache.enabled", "\u00a0false");
        assertTrue(SpirvDiskCache.enabled());
        System.clearProperty("facet.spirvCache.enabled");
        assertTrue(SpirvDiskCache.enabled());
    }
}
