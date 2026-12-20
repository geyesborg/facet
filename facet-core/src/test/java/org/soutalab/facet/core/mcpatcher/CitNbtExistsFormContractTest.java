package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code exists:} conditions: {@code exists:true}
 * matches when the path is defined at all, {@code exists:false} when
 * it is not (OptiDocs syntax, exists prefix). Every case runs the
 * production refusal check or matcher; the neighbours pin that plain
 * matching is unchanged, a body other than true/false refuses, and
 * compound {@code raw:} bodies stay refused (scalar raw: is F48).
 */
class CitNbtExistsFormContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void existsTrueMatchesOnlyWhenDefined() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Name", "exists:true"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Lore", "exists:true"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "display.Name", "exists:true"));
    }

    @Test
    void existsFalseMatchesOnlyWhenAbsent() {
        Map<String, Object> nbt = Map.of("display", Map.of("Name", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Name", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.Lore", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of(), "display.Name", "exists:false"));
    }

    @Test
    void anyValueTypeCountsAsDefined() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 0), "n", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", ""), "n", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", List.of()), "n", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", Map.of()), "n", "exists:true"));
    }

    @Test
    void listWildcardAndIndexPathsApply() {
        Map<String, Object> nbt = Map.of("ench",
                List.of(Map.of("id", 16), Map.of("id", 21, "lvl", 5)));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.*.lvl", "exists:true"),
                "defined in any element");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "ench.*.lvl", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.0.lvl", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.1.lvl", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.9", "exists:false"),
                "an out-of-range index is not defined");
    }

    @Test
    void negatedFormInverts() {
        Map<String, Object> nbt = Map.of("n", 5);
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "n", "!exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "n", "!exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of(), "n", "!exists:true"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "n", "!exists:false"));
    }

    @Test
    void rulesUsingTheFormAreAccepted() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.display.Name=exists:true\n")));
        assertNull(CitRule.refusal(props(ARMOR + "nbt.ench.*.lvl=!exists:false\n")));
    }

    @Test
    void malformedBodiesAreRefused() {
        for (String form : new String[]{"exists:", "exists:yes", "exists:True",
                "exists:1"}) {
            String reason = CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n"));
            assertTrue(reason != null && reason.contains("invalid exists"),
                    form + " -> " + reason);
            assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", form));
            assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "!" + form),
                    "a negated bad exists must not turn into match-all: " + form);
            assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "n", "!" + form),
                    "nor match on absence: " + form);
        }
    }

    @Test
    void plainAndRangeFormsAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 42), "n", "42"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "n", "42"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 5), "n", "range:0-100"));
    }

    @Test
    void typedArrayRawFormStaysRefused() {
        String reason = CitRule.refusal(props(ARMOR + "nbt.n=raw:[I;1,2]\n"));
        assertTrue(reason != null && reason.contains("not supported"), String.valueOf(reason));
    }
}
