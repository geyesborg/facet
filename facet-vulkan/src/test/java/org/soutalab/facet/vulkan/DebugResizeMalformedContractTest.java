package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A malformed debug-resize extent is refused, not thrown out of the
 * probe, and property whitespace is ASCII: a control-padded extent is
 * unreadable instead of {@code String.trim} canonicalising it onto a
 * real size that resizes the window. Drives the production
 * {@code facet$parseDebugResizeTo} seat.
 */
class DebugResizeMalformedContractTest {

    @Test
    void malformedAndControlPaddedExtentsAreRefused() {
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("widextall"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280x"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280x720x1"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("9999999999x720"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280X720"));

        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("\u001C1280x720"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280x720\u001F"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("\u00001280x720"));
        assertNull(Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280x\u001C720"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertArrayEquals(new int[] {1280, 720},
                Lane2ImmediateRecorder.facet$parseDebugResizeTo("1280x720"));
        assertArrayEquals(new int[] {1280, 720},
                Lane2ImmediateRecorder.facet$parseDebugResizeTo(" 1280 x 720 "));
        assertArrayEquals(new int[] {1280, 720},
                Lane2ImmediateRecorder.facet$parseDebugResizeTo("\t1280x720\r\n"));
        assertArrayEquals(new int[] {0, -1},
                Lane2ImmediateRecorder.facet$parseDebugResizeTo("0x-1"));
    }
}
