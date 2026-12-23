package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Property whitespace is ASCII: a control-padded announce-growth step is
 * unreadable and refused, instead of {@code String.trim} canonicalising
 * it onto a real extent that announces/grows the image. Drives the
 * production {@code facet$parseAnnounceGrowth} seat.
 */
class AnnounceGrowthControlPaddedContractTest {

    @Test
    void controlPaddedStepsAreUnreadable() {
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("\u001C512x512"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("4096x4224\u001F"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("\u0000512x512"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("512x\u001C512"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertArrayEquals(new int[] {512, 512},
                Lane2ImmediateRecorder.facet$parseAnnounceGrowth("512x512"));
        assertArrayEquals(new int[] {4096, 4224},
                Lane2ImmediateRecorder.facet$parseAnnounceGrowth(" 4096 x 4224 "));
        assertArrayEquals(new int[] {512, 512},
                Lane2ImmediateRecorder.facet$parseAnnounceGrowth("\t512X512\r\n"));
        assertArrayEquals(new int[] {-1, -2},
                Lane2ImmediateRecorder.facet$parseAnnounceGrowth("-1x-2"));

        assertThrows(RuntimeException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth(""));
        assertThrows(RuntimeException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("wide"));
        assertThrows(NumberFormatException.class,
                () -> Lane2ImmediateRecorder.facet$parseAnnounceGrowth("9999999999x1"));
    }
}
