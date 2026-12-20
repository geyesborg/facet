package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code raw:} compound/list bodies (round 23
 * F54): exact typed SNBT matching for compounds and lists nesting
 * scalars, so {@code raw:{a:64s}} is not the int compound
 * {@code {a:64}}. Compound key order is insensitive, list order is
 * not. Typed arrays ({@code [B;...]}, {@code [I;...]},
 * {@code [L;...]}) and malformed bodies stay refused naming the
 * form. Every case runs the production refusal check or matcher.
 */
class CitNbtRawCompoundListContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void compoundMatchesExactTypedValues() {
        Map<String, Object> nbt = Map.of("tag", Map.of("a", (short) 64, "b", "x"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{a:64s,b:\"x\"}"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{b:x,a:64s}"),
                "compound key order does not matter");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{a:64,b:\"x\"}"),
                "a short element is not an int element");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{a:64s}"),
                "a missing key is not an exact compound");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{a:64s,b:\"x\",c:1}"));
    }

    @Test
    void listMatchesInOrderWithExactTypes() {
        Map<String, Object> nbt = Map.of("tag", List.of(1, (short) 2, 3.0f));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:[1,2s,3.0f]"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:[2s,1,3.0f]"),
                "list order matters");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:[1,2,3.0f]"),
                "a short element is not an int element");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("tag", List.of()), "tag", "raw:[]"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("tag", Map.of()), "tag", "raw:{}"));
    }

    @Test
    void nestedCompoundsAndListsMatch() {
        Map<String, Object> nbt = Map.of("tag",
                Map.of("ench", List.of(Map.of("id", (short) 33, "lvl", (short) 1))));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag",
                "raw:{ench:[{lvl:1s,id:33s}]}"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag",
                "raw:{ench:[{lvl:1,id:33s}]}"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag",
                "raw:pattern:*33s*"),
                "combinable prefixes see the canonical compound form");
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag",
                "!raw:{ench:[]}"), "negation still applies");
    }

    @Test
    void quotedKeysAndWhitespaceMatch() {
        Map<String, Object> nbt = Map.of("tag", Map.of("a b", 1));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag", "raw:{ \"a b\" : 1 }"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("tag", List.of(1, 2)), "tag", "raw:[ 1 , 2 ]"));
    }

    @Test
    void compoundListAcceptedTypedArrayAndMalformedRefused() {
        assertNull(CitRule.refusal(props(ARMOR
                + "nbt.tag=raw:{a:64s,b:[1,2]}\nnbt.list=!raw:[{id:33s}]\n")));
        for (String form : List.of("raw:[I;1,2]", "raw:[B;1b]", "raw:[L;1L]",
                "raw:{a:1", "raw:[1,2", "raw:{a:}", "raw:{:1}", "raw:[1,,2]",
                "raw:{a:1}extra", "raw:[1] [2]", "raw:{a:99999999999999999999}")) {
            assertTrue(CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n")) != null,
                    form + " must refuse");
        }
    }
}
