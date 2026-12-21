package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} value-form prefixes: {@code regex:},
 * {@code iregex:}, {@code pattern:}, {@code ipattern:},
 * {@code range:} and {@code raw:} (including the combinable
 * inner forms behind {@code raw:}) are recognised in any case,
 * as {@code exists:} already is. Neighbours pin that bodies and
 * plain values keep their exact case and garbage still refuses.
 */
class CitNbtUppercasePrefixesContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    @Test
    void uppercasePrefixesMatch() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"), "n", 5);
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "REGEX:Excal.*"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "Iregex:excal.*"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "PATTERN:Excal*"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "Ipattern:excal*"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "n", "RANGE:1-10"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "n", "RAW:5"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "RAW:PATTERN:\"Excal*\""));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "!REGEX:Excal.*"));
    }

    @Test
    void bodiesAndPlainValuesKeepExactCase() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "REGEX:excal.*"),
                "regex body stays case-sensitive");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "PATTERN:excal*"),
                "pattern body stays case-sensitive");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "TRUE"), "n", "TRUE"),
                "plain values keep their exact case");
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", "true"), "n", "TRUE"));
    }

    @Test
    void rulesAcceptedAndGarbageStillRefused() {
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.display.Name=REGEX:Excal.*\n")));
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=RANGE:1-10\n")));
        String regex = CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=REGEX:[\n"));
        assertTrue(regex != null && regex.contains("invalid regex"), String.valueOf(regex));
        String range = CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=RANGE:banana\n"));
        assertTrue(range != null && range.contains("invalid range"), String.valueOf(range));
        String rawRange = CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=RAW:RANGE:1-10\n"));
        assertTrue(rawRange != null && rawRange.contains("not supported"),
                String.valueOf(rawRange));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "REGEX:["));
    }
}
