package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The face-table watch specs are read from bounds in the raw property
 * instead of a regex split plus a trimmed copy per part, and each
 * spec's name/meta fields trim by bounds instead of substring-then-trim;
 * the grammar is unchanged, including empty segments dropping and
 * ASCII-only token whitespace.
 */
class FaceTableCensusWatchSpecBoundsContractTest {

    @Test
    void canonicalAndMultipleSpecsAreUnchanged() {
        assertArrayEquals(new String[] {"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:concrete:0"));
        assertArrayEquals(new String[] {"minecraft:stone:1", "minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:stone:1;minecraft:concrete:0"));
        assertArrayEquals(new String[] {"minecraft:stone:1", "minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(" minecraft:stone:1 ;\tminecraft:concrete:0\r\n"));
    }

    @Test
    void emptyAndWhitespaceOnlySegmentsStillDrop() {
        assertArrayEquals(new String[] {"minecraft:stone:1", "minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(";minecraft:stone:1;;  ;minecraft:concrete:0;"));
        assertArrayEquals(new String[] {"minecraft:stone:1"},
                FaceTableCensus.parseWatchSpecs("minecraft:stone:1;;;"));
        assertArrayEquals(new String[] {"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(""));
        assertArrayEquals(new String[] {"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("; ;\t;"));
    }

    @Test
    void controlAndUnicodePadsStillKeepTheirPad() {
        assertArrayEquals(new String[] {"\u001cminecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(" \u001cminecraft:concrete:0 "));
        assertArrayEquals(new String[] {"minecraft:stone:1\u2003", "minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:stone:1\u2003;minecraft:concrete:0"));
        assertArrayEquals(new String[] {"\u0001"},
                FaceTableCensus.parseWatchSpecs(" \u0001 "));
    }

    @Test
    void splitWatchSpecFieldsAreUnchanged() {
        assertArrayEquals(new String[] {"minecraft:concrete", "0"},
                FaceTableCensus.splitWatchSpec("minecraft:concrete:0"));
        assertArrayEquals(new String[] {"minecraft:stone", "0"},
                FaceTableCensus.splitWatchSpec(" minecraft:stone : 0 "));
        assertArrayEquals(new String[] {"minecraft:stone\u001c", "\u001c0"},
                FaceTableCensus.splitWatchSpec("minecraft:stone\u001c:\u001c0"));
        assertArrayEquals(new String[] {"minecraft:stone", ""},
                FaceTableCensus.splitWatchSpec("minecraft:stone:  "));
        assertArrayEquals(new String[] {"", "0"},
                FaceTableCensus.splitWatchSpec(" :0"));
    }

    @Test
    void splitWatchSpecMalformedStillRefuses() {
        assertNull(FaceTableCensus.splitWatchSpec("stone"));
        assertNull(FaceTableCensus.splitWatchSpec(":0"));
        assertNull(FaceTableCensus.splitWatchSpec(""));
    }
}
