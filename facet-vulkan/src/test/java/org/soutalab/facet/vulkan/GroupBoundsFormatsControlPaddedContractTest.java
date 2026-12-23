package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded group-bounds format id is
 * unreadable and narrows nothing, instead of {@code String.trim}
 * canonicalising it onto a real layout id. Drives the production
 * {@code groupBoundsFormats} seat.
 */
class GroupBoundsFormatsControlPaddedContractTest {

    @Test
    void controlPaddedIdsNarrowNothing() {
        assertNull(Lane2ImmediateRecorder.groupBoundsFormats("\u001C6"));
        assertNull(Lane2ImmediateRecorder.groupBoundsFormats("6\u001F"));
        boolean[] wanted = Lane2ImmediateRecorder.groupBoundsFormats("6,\u00007");
        assertTrue(wanted[6]);
        assertFalse(wanted[7]);
    }

    @Test
    void asciiPaddedAndOtherEntriesAreUnchanged() {
        boolean[] wanted = Lane2ImmediateRecorder.groupBoundsFormats(" 6 ,\t7\r\n");
        assertTrue(wanted[6]);
        assertTrue(wanted[7]);
        assertFalse(wanted[5]);

        assertNull(Lane2ImmediateRecorder.groupBoundsFormats(""));
        assertNull(Lane2ImmediateRecorder.groupBoundsFormats(null));
        assertNull(Lane2ImmediateRecorder.groupBoundsFormats("wide,-1,999999"));
        assertTrue(Lane2ImmediateRecorder.groupBoundsFormats("0")[0]);
    }
}
