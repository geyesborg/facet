package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the GPU vertex repack
 * opt-out stays enabled, instead of disabling GPU vertex repack because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * helper {@code isEnabledByProperty} reads through.
 */
class PackGpuVertexRepackSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("fal\u017fe"));
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("false"));
        assertFalse(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("FALSE"));
        assertFalse(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("False"));
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("true"));
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled("anything"));
        assertTrue(PackGpuVertexRepack.gpuVertexRepackPropertyEnabled(null));
    }
}
