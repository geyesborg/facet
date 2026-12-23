package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded immediate-format id is
 * unreadable and admits nothing, instead of {@code String.trim}
 * canonicalising it onto a real format id. Drives the production
 * {@code buildAcceptedFormats} seat.
 */
class AcceptedFormatsControlPaddedContractTest {

    @Test
    void controlPaddedIdsAdmitNothing() {
        assertFalse(Lane2ImmediateRecorder.buildAcceptedFormats("\u001C3")[3]);
        assertFalse(Lane2ImmediateRecorder.buildAcceptedFormats("3\u001F")[3]);
        boolean[] table = Lane2ImmediateRecorder.buildAcceptedFormats("1,\u00003,4");
        assertTrue(table[1]);
        assertFalse(table[3]);
        assertTrue(table[4]);
    }

    @Test
    void asciiPaddedAndOtherEntriesAreUnchanged() {
        boolean[] table = Lane2ImmediateRecorder.buildAcceptedFormats(" 3 ,\t4\r\n");
        assertTrue(table[3]);
        assertTrue(table[4]);
        assertFalse(table[1]);

        boolean[] plain = Lane2ImmediateRecorder.buildAcceptedFormats("1,3,4,5");
        assertTrue(plain[1]);
        assertTrue(plain[3]);
        assertTrue(plain[4]);
        assertTrue(plain[5]);
        assertFalse(plain[2]);

        boolean[] empty = Lane2ImmediateRecorder.buildAcceptedFormats("");
        for (boolean admitted : empty) {
            assertFalse(admitted);
        }
        boolean[] unreadable = Lane2ImmediateRecorder.buildAcceptedFormats("wide,-1,999999");
        for (boolean admitted : unreadable) {
            assertFalse(admitted);
        }
    }
}
