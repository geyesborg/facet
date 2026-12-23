package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A Unicode-digit {@code -Dfacet.vulkan.modelSegmentRecords} value must not
 * seat as the canonical count: {@code Integer.parseInt} accepts Unicode
 * digits through {@code Character.digit}, so a fullwidth, Arabic-Indic or
 * Devanagari count canonicalised (and clamped) instead of falling back to
 * the default like a control- or em-space-padded value. Canonical,
 * ASCII-padded, plus-signed and leading-zero counts still resolve.
 */
class ModelRecordCapacityUnicodeDigitContractTest {

    @Test
    void unicodeDigitValueFallsBackToDefault() {
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("\uff16\uff15\uff15\uff13\uff16"),
                "a fullwidth count must miss like a control-padded one");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("\u0666\u0665\u0665\u0663\u0666"),
                "an Arabic-Indic count must miss like a control-padded one");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("\u096c\u096b\u096b\u0969\u096c"),
                "a Devanagari count must miss like a control-padded one");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("6\uff15536"),
                "a mixed ASCII/fullwidth count must miss");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("+\uff16\uff15\uff15\uff13\uff16"),
                "a plus sign must not rescue a fullwidth count");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve(" \uff16\uff15\uff15\uff13\uff16 "),
                "ASCII padding must not rescue a fullwidth count");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("\uff11"),
                "a fullwidth below-floor count must fall back, not clamp to MIN");
        assertEquals(ModelRecordCapacity.DEFAULT,
                ModelRecordCapacity.resolve("\uff19\uff19\uff19\uff19\uff19\uff19\uff19\uff19\uff19"),
                "a fullwidth above-ceiling count must fall back, not clamp to MAX");
    }

    @Test
    void canonicalAndAsciiPaddedValuesStillResolve() {
        assertEquals(65536, ModelRecordCapacity.resolve("65536"));
        assertEquals(65536, ModelRecordCapacity.resolve(" 65536 "));
        assertEquals(65536, ModelRecordCapacity.resolve("\t65536\u000b"));
        assertEquals(65536, ModelRecordCapacity.resolve("+65536"));
        assertEquals(65536, ModelRecordCapacity.resolve("065536"));
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("1"),
                "a below-floor count still clamps to MIN");
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("-5"),
                "a negative count still clamps to MIN");
        assertEquals(ModelRecordCapacity.MAX, ModelRecordCapacity.resolve("999999999"),
                "an above-ceiling count still clamps to MAX");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("9999999999"),
                "an overflowing count still falls back");
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve(null));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve(""));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("   "));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("garbage"));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("\u001c65536"),
                "a control-padded value still falls back");
    }
}
