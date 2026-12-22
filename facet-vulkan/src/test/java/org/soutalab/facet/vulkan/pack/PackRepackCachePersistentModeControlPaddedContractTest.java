/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Token whitespace is ASCII: a control-padded persistent mode falls back
 * to the host-visible default like an em-space pad already does, instead
 * of landing as canonical because {@code String.trim} removed the pad.
 */
class PackRepackCachePersistentModeControlPaddedContractTest {

    @Test
    void controlPaddedModesFallBackToHostVisible() {
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("\u001coff"));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("device_local\u001d"));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("\u0001vram\u0001"));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse(" \u001cOFF "));
    }

    @Test
    void unicodePaddedModesStillFallBackToHostVisible() {
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("\u2003off"));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("device_local\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndUnknownAreUnchanged() {
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("host"));
        assertEquals(PackRepackCache.PersistentMode.DISABLED,
                PackRepackCache.PersistentMode.parse(" off "));
        assertEquals(PackRepackCache.PersistentMode.DISABLED,
                PackRepackCache.PersistentMode.parse("\t\n\u000bOFF\u000c\r"));
        assertEquals(PackRepackCache.PersistentMode.DEVICE_LOCAL,
                PackRepackCache.PersistentMode.parse("device_local"));
        assertEquals(PackRepackCache.PersistentMode.DEVICE_LOCAL,
                PackRepackCache.PersistentMode.parse(" VRAM "));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("unknown"));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse(""));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse("   "));
        assertEquals(PackRepackCache.PersistentMode.HOST_VISIBLE,
                PackRepackCache.PersistentMode.parse(null));
    }
}
