package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code raw:} typed-array bodies (round 23 F62,
 * the support follow-up queued when F54 refused them): exact SNBT
 * matching for {@code [B;...]}/{@code [I;...]}/{@code [L;...]}
 * against the flattened {@code byte[]}/{@code int[]}/{@code long[]}
 * value, element type included. A byte array is not a list of
 * bytes and not an int array; wrong-suffix, decimal and
 * out-of-range elements refuse whole. Every case runs the
 * production refusal check or matcher.
 */
class CitNbtRawTypedArrayContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void byteIntLongArraysMatchExactly() {
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, -2}), "n", "raw:[B;1b,-2b]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, -2}), "n", "raw:[B;1,-2]"),
                "plain integers in range normalise to the array type");
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{1, 70000}), "n", "raw:[I;1,70000]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new long[]{1L, 7000000000L}), "n", "raw:[L;1L,7000000000L]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[0]), "n", "raw:[B;]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, -2}), "n", "raw:[B;-2b,1b]"),
                "array order matters");
    }

    @Test
    void arrayTypeIsNotAListOrAnotherArray() {
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, 2}), "n", "raw:[1b,2b]"),
                "a byte array is not a list of bytes");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", List.of((byte) 1, (byte) 2)), "n", "raw:[B;1b,2b]"),
                "a list of bytes is not a byte array");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{1, 2}), "n", "raw:[B;1b,2b]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, 2}), "n", "raw:[I;1,2]"));
    }

    @Test
    void nestedInCompoundAndList() {
        Map<String, Object> nbt = Map.of("tag",
                Map.of("data", new int[]{3, 4}, "kind", (byte) 1));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag",
                "raw:{kind:1b,data:[I;3,4]}"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag",
                "raw:{kind:1b,data:[B;3b,4b]}"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", List.of(new byte[]{5})), "n", "raw:[[B;5b]]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{3, 4}), "n", "raw:pattern:[I;3,*]"),
                "combinable prefixes see the canonical typed-array form");
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{3, 4}), "n", "!raw:[I;4,3]"),
                "negation still applies");
    }

    @Test
    void typedArrayAcceptedWrongElementRefused() {
        assertNull(CitRule.refusal(props(ARMOR
                + "nbt.a=raw:[B;1b,-2]\nnbt.b=!raw:[I;1,2]\nnbt.c=raw:[L;1L]\n")));
        for (String form : List.of("raw:[B;999]", "raw:[B;1s]", "raw:[I;1b]",
                "raw:[I;1L]", "raw:[L;1b]", "raw:[B;1.0]", "raw:[I;\"1\"]",
                "raw:[B;1,,2]", "raw:[I;1,2", "raw:[X;1]", "raw:{a:[B;999]}")) {
            assertTrue(CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n")) != null,
                    form + " must refuse");
        }
    }
}
