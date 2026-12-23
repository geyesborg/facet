package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property whitespace is ASCII: a control-padded announce-repeat count is
 * unreadable and targets zero, instead of {@code String.trim}
 * canonicalising it onto a real count that runs the memory-pressure
 * probe. Drives the production {@code facet$parseAnnounceRepeat} seat.
 */
class AnnounceRepeatControlPaddedContractTest {

    @Test
    void controlPaddedCountsTargetZero() {
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("\u001C32"));
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("32\u001F"));
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("\u000032"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertEquals(32, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("32"));
        assertEquals(32, Lane2ImmediateRecorder.facet$parseAnnounceRepeat(" 32 "));
        assertEquals(32, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("\t32\r\n"));
        assertEquals(32, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("+32"));
        assertEquals(-3, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("-3"));

        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat(""));
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat(null));
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("wide"));
        assertEquals(0, Lane2ImmediateRecorder.facet$parseAnnounceRepeat("9999999999"));
    }
}
