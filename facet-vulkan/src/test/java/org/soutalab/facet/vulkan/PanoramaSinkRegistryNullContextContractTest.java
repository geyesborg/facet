package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The registry is documented "Cleared never: a renderer reload creates a new
 * context and overwrites", but {@code noteLiveContext(null)} used to clear
 * the noted context silently, desyncing the wiring from the installed
 * backend until the next install. A null note is refused instead, and the
 * previously noted context (or the pre-install null) is left untouched.
 */
class PanoramaSinkRegistryNullContextContractTest {

    @Test
    void nullNoteIsRefused() {
        assertThrows(NullPointerException.class,
                () -> PanoramaSinkRegistry.noteLiveContext(null));
    }

    @Test
    void refusedNullNoteLeavesRegistryUnchanged() {
        VulkanContext before = PanoramaSinkRegistry.liveContext();
        assertThrows(NullPointerException.class,
                () -> PanoramaSinkRegistry.noteLiveContext(null));
        assertSame(before, PanoramaSinkRegistry.liveContext());
    }
}
