/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Control pads around the meta colon of a face-table watch spec: token whitespace
 * is ASCII, so the pad is kept and the spec stays unresolved like an em-space pad,
 * instead of landing as canonical because {@code String.trim} removed the pad.
 */
class FaceTableWatchSpecFieldsControlPaddedContractTest {

    @Test
    void controlPaddedInnerFieldsKeepTheirPad() {
        assertArrayEquals(new String[] {"minecraft:stone\u001c", "0"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\u001c:0"));
        assertArrayEquals(new String[] {"minecraft:stone", "\u001c0"},
                FaceTableCensus.splitWatchSpec("minecraft:stone:\u001c0"));
        assertArrayEquals(new String[] {"minecraft:stone\u0001", "0\u001d"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\u0001:0\u001d"));
    }

    @Test
    void asciiPaddedInnerFieldsStillLandAsCanonical() {
        assertArrayEquals(new String[] {"minecraft:stone", "0"},
                FaceTableCensus.splitWatchSpec("minecraft:stone : 0"));
        assertArrayEquals(new String[] {"minecraft:stone", "1"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\t:\r\n1"));
        assertArrayEquals(new String[] {"minecraft:stone", "2"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\u000b:\f2"));
    }

    @Test
    void canonicalUnicodePaddedAndMalformedAreUnchanged() {
        assertArrayEquals(new String[] {"minecraft:concrete", "0"},
                FaceTableCensus.splitWatchSpec("minecraft:concrete:0"));
        assertArrayEquals(new String[] {"minecraft:stone\u2003", "0"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\u2003:0"));
        assertArrayEquals(new String[] {"minecraft:stone", "\u00a00"},
                FaceTableCensus.splitWatchSpec("minecraft:stone:\u00a00"));
        assertArrayEquals(new String[] {"minecraft:stone", ""},
                FaceTableCensus.splitWatchSpec("minecraft:stone:"));
        assertNull(FaceTableCensus.splitWatchSpec("stone"));
        assertNull(FaceTableCensus.splitWatchSpec(":0"));
        assertNull(FaceTableCensus.splitWatchSpec(""));
    }
}
