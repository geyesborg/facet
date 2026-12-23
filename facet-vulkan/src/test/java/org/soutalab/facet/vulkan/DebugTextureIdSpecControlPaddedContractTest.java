package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded debug texture id is a
 * malformed entry selecting nothing, instead of {@code String.trim}
 * canonicalising it and activating the dump/replace/skip. Drives the
 * spec-taking parse seats the static initializers read.
 */
class DebugTextureIdSpecControlPaddedContractTest {

    @Test
    void controlPaddedIdsSelectNothing() {
        assertNull(Lane2ImmediateRecorder.dumpTextureIds("\\u001C23"));
        assertNull(Lane2ImmediateRecorder.dumpTextureIds("23\\u001F"));
        assertNull(Lane2ImmediateRecorder.dumpTextureIds("\\u001C"));
        assertNull(Lane2ImmediateRecorder.skipTextureIds("\\u00003"));
        assertNull(Lane2ImmediateRecorder.replaceTextureIds("\\u001C23:10"));
        assertNull(Lane2ImmediateRecorder.replaceTextureIds("23:\\u001C10"));
        it.unimi.dsi.fastutil.ints.IntOpenHashSet mixed =
                Lane2ImmediateRecorder.dumpTextureIds("23,\\u001C24");
        assertTrue(mixed.contains(23));
        assertFalse(mixed.contains(24));
        assertEquals(1, mixed.size());
    }

    @Test
    void asciiPaddedSpecsAreUnchanged() {
        it.unimi.dsi.fastutil.ints.IntOpenHashSet dump =
                Lane2ImmediateRecorder.dumpTextureIds(" 23 ,\\t24\\r\\n");
        assertTrue(dump.contains(23));
        assertTrue(dump.contains(24));
        assertTrue(Lane2ImmediateRecorder.skipTextureIds("3,4").contains(4));
        assertEquals(10, Lane2ImmediateRecorder.replaceTextureIds(" 23 : 10 ").get(23));
        assertEquals(0, Lane2ImmediateRecorder.replaceTextureIds("23:0").get(23));
        assertNull(Lane2ImmediateRecorder.dumpTextureIds(""));
        assertNull(Lane2ImmediateRecorder.dumpTextureIds("  "));
        assertNull(Lane2ImmediateRecorder.dumpTextureIds(null));
        assertNull(Lane2ImmediateRecorder.skipTextureIds(null));
        assertNull(Lane2ImmediateRecorder.replaceTextureIds(null));
    }
}
