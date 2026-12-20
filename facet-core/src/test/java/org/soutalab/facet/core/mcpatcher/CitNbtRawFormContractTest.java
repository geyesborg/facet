package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code raw:} conditions (round 23 F48): exact
 * typed SNBT scalar matching (OptiDocs syntax, raw prefix), so a
 * short {@code 64s} is not the int {@code 64} and a float
 * {@code 10.0f} is not the double {@code 10.0d}. Combinable
 * {@code raw:pattern:}/{@code raw:regex:} forms match against the
 * raw form. Compound/list bodies are covered by
 * {@link CitNbtRawCompoundListContractTest}; typed-array bodies and
 * {@code raw:range:}/{@code raw:exists:} combos stay refused; plain
 * matching is
 * unchanged. Every case runs the production refusal check or
 * matcher.
 */
class CitNbtRawFormContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void typedIntegralFormsAreExact() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (short) 64), "n", "raw:64s"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "raw:64s"),
                "an int tag is not a short");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "raw:64"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", (short) 64), "n", "raw:64"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (byte) 1), "n", "raw:1b"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (byte) 1), "n", "raw:true"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (byte) 0), "n", "raw:false"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 64L), "n", "raw:64L"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "raw:64L"));
    }

    @Test
    void typedDecimalFormsAreExact() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0f), "n", "raw:10.0f"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 10.0d), "n", "raw:10.0f"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0d), "n", "raw:10.0d"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0d), "n", "raw:10.0"),
                "a bare decimal is a double");
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 10), "n", "raw:10.0"));
    }

    @Test
    void stringFormsMatchQuotedAndUnquoted() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "raw:\"Excalibur\""));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "raw:'Excalibur'"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "raw:Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "raw:excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", "a\"b"), "n", "raw:\"a\\\"b\""));
    }

    @Test
    void combinablePrefixesMatchAgainstRawForm() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (short) 64), "n", "raw:pattern:*s"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "raw:pattern:*s"),
                "the pattern sees the suffix, so an int has no s suffix");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0f), "n", "raw:regex:10\\.0f"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "Ab"), "n", "raw:ipattern:\"ab\""));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (byte) 1), "n", "raw:iregex:1B"));
    }

    @Test
    void negationAndAbsentPath() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "!raw:64s"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", (short) 64), "n", "!raw:64s"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "n", "raw:64s"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", Map.of("a", 1)), "n", "raw:64s"),
                "a compound is not the scalar 64s");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", List.of(64)), "n", "raw:64s"));
    }

    @Test
    void scalarRawIsAcceptedAndTypedArrayStaysRefused() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.n=raw:64s\nnbt.m=!raw:10.0f\n"
                + "nbt.s=raw:pattern:\"Ex*\"\n")));
        for (String form : List.of("raw:[I;1,2]",
                "raw:range:1-5", "raw:exists:true", "raw:", "raw:99999999999999999999")) {
            assertTrue(CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n")) != null,
                    form + " must refuse");
        }
    }

    @Test
    void plainMatchingUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", (short) 64), "n", "64"),
                "plain form still stringifies without the suffix");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "Excalibur"), "n", "Excalibur"));
    }
}
