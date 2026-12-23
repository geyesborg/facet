package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Property whitespace is ASCII: a control-padded JM tile-dump extent is
 * malformed and parses to null, instead of {@code String.trim}
 * canonicalising it onto a real extent that arms the dump. Drives the
 * production {@code jmParseTileDumpExtent} seat.
 */
class JmTileDumpExtentControlPaddedContractTest {

    @Test
    void controlPaddedExtentsAreMalformed() {
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("\u001C800x600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("800x600\u001F"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("800\u0000x600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent(" \u0000800x600"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertArrayEquals(new int[] {800, 600},
                Lane2ImmediateRecorder.jmParseTileDumpExtent("800x600"));
        assertArrayEquals(new int[] {800, 600},
                Lane2ImmediateRecorder.jmParseTileDumpExtent(" \t800 x\t600\r\n"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent(null));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("800600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("x600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("800x"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("0x600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("-800x600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("widex600"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("800X600"));
    }
}
