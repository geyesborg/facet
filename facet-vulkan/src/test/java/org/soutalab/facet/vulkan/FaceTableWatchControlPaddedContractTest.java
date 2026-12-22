/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Token whitespace is ASCII: a control-padded face-table watch spec
 * stays unresolved like an em-space pad already does, instead of
 * landing as canonical because {@code String.trim} removed the pad.
 */
class FaceTableWatchControlPaddedContractTest {

    @Test
    void controlPaddedSpecsDoNotLandCanonical() {
        assertNotEquals("minecraft:concrete:0",
                FaceTableCensus.parseWatchSpecs("\u001cminecraft:concrete:0")[0]);
        assertNotEquals("minecraft:concrete:0",
                FaceTableCensus.parseWatchSpecs("minecraft:concrete:0\u001d")[0]);
        assertNotEquals("minecraft:concrete:0",
                FaceTableCensus.parseWatchSpecs("\u0001minecraft:concrete:0\u0001")[0]);
        assertArrayEquals(new String[]{"minecraft:stone:1", "\u001cminecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:stone:1; \u001cminecraft:concrete:0 "));
    }

    @Test
    void unicodePaddedSpecsStillDoNotLandCanonical() {
        assertNotEquals("minecraft:concrete:0",
                FaceTableCensus.parseWatchSpecs("\u2003minecraft:concrete:0")[0]);
        assertNotEquals("minecraft:concrete:0",
                FaceTableCensus.parseWatchSpecs("minecraft:concrete:0\u2003")[0]);
    }

    @Test
    void canonicalAsciiPaddedAndEmptyAreUnchanged() {
        assertArrayEquals(new String[]{"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:concrete:0"));
        assertArrayEquals(new String[]{"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(" minecraft:concrete:0 "));
        assertArrayEquals(new String[]{"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("\t\n\u000bminecraft:concrete:0\f\r"));
        assertArrayEquals(new String[]{"minecraft:stone:1", "minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("minecraft:stone:1;minecraft:concrete:0"));
        assertArrayEquals(new String[]{"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs(""));
        assertArrayEquals(new String[]{"minecraft:concrete:0"},
                FaceTableCensus.parseWatchSpecs("   "));
    }
}
