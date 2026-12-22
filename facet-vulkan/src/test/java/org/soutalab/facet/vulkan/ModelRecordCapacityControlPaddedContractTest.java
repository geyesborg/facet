package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A control-padded {@code -Dfacet.vulkan.modelSegmentRecords} value must not
 * seat as the canonical count: switch whitespace is ASCII, so a pad such as
 * U+001C stays attached and the value falls back to the default, exactly
 * like an em-space pad. Canonical and ASCII-padded counts still resolve.
 */
class ModelRecordCapacityControlPaddedContractTest {

    @Test
    void controlPaddedValueFallsBackToDefault() {
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("\u001c65536"),
                "a leading control pad must miss like an em-space pad");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("65536\u001d"),
                "a trailing control pad must miss like an em-space pad");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("\u000165536"),
                "a U+0001 pad must miss like an em-space pad");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("\u200365536"),
                "an em-space-padded value already falls back and must keep falling back");
    }

    @Test
    void canonicalAndAsciiPaddedValuesStillResolve() {
        assertEquals(65536, ModelRecordCapacity.resolve("65536"));
        assertEquals(65536, ModelRecordCapacity.resolve(" 65536 "));
        assertEquals(65536, ModelRecordCapacity.resolve("\t65536\u000b"));
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("1"),
                "a below-floor count still clamps to MIN");
        assertEquals(ModelRecordCapacity.MAX, ModelRecordCapacity.resolve("999999999"),
                "an above-ceiling count still clamps to MAX");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve(null));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve(""));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("   "));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("garbage"));
    }
}
