package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Property whitespace is ASCII: a control-padded announce-large extent is
 * unreadable and refused, instead of {@code String.trim} canonicalising
 * it onto a real extent that announces the atlas-sized image. Drives the
 * production {@code facet$parseAnnounceLarge} seat.
 */
class AnnounceLargeControlPaddedContractTest {

    @Test
    void controlPaddedExtentsAreUnreadable() {
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("\u001C4096x4224"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("4096x4224\u001F"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("\u00004096x4224"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("4096x\u001C4224"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertArrayEquals(new int[] {4096, 4224},
                Lane2ImmediateRecorder.facet$parseAnnounceLarge("4096x4224"));
        assertArrayEquals(new int[] {4096, 4224},
                Lane2ImmediateRecorder.facet$parseAnnounceLarge(" 4096 x 4224 "));
        assertArrayEquals(new int[] {4096, 4224},
                Lane2ImmediateRecorder.facet$parseAnnounceLarge("\t4096X4224\r\n"));
        assertArrayEquals(new int[] {-1, -2},
                Lane2ImmediateRecorder.facet$parseAnnounceLarge("-1x-2"));

        assertThrows(RuntimeException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge(""));
        assertThrows(RuntimeException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("wide"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceLarge("9999999999x1"));
    }
}
