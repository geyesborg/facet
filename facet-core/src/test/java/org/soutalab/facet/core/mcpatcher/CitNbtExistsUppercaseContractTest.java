package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code exists:} spelling: the prefix and the
 * {@code true}/{@code false} body are recognised in any case
 * ({@code EXISTS:TRUE} means {@code exists:true}), as CIT
 * type/hand/boolean values already are. Neighbours pin that a
 * garbage body still refuses and plain values stay exact.
 */
class CitNbtExistsUppercaseContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    @Test
    void uppercasePrefixAndBodyMatch() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "EXISTS:TRUE"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "exists:True"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Lore", "Exists:TRUE"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Lore", "EXISTS:FALSE"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "exists:False"));
    }

    @Test
    void negatedUppercaseFormInverts() {
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "!EXISTS:TRUE"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of(), "n", "!Exists:True"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "!EXISTS:FALSE"));
    }

    @Test
    void rulesAcceptedAndGarbageStillRefused() {
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.display.Name=EXISTS:TRUE\n")));
        String reason = CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=EXISTS:yes\n"));
        assertTrue(reason != null && reason.contains("invalid exists"),
                String.valueOf(reason));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "EXISTS:yes"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "TRUE"), "n", "TRUE"),
                "plain values keep their exact case");
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", "true"), "n", "TRUE"));
    }
}
