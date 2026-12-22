package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code raw:} bodies separate on ASCII SNBT
 * whitespace only: an em, ideographic or line-separator space (or
 * an FS control) inside a compound, list, typed array or scalar
 * refuses instead of landing as exact SNBT. Canonical space and
 * tab forms are unchanged. Every case runs the production matcher
 * or refusal check.
 */
class CitRawUnicodeWhitespaceContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static final Map<String, Object> NBT = Map.of("n", Map.of("a", 1));

    @Test
    void unicodeSpaceInCompoundRefuses() {
        for (String form : List.of(
                "raw:{a:\u20031}",
                "raw:{a\u3000:1}",
                "raw:{\u2028a:1}",
                "raw:{a:1}\u2003",
                "raw:{a:1\u001C}")) {
            assertFalse(CitMatcher.nbtConditionMatches(NBT, "n", form), form);
            assertNotNull(CitRule.refusal(
                    McPatcherProperties.parse(ARMOR + "nbt.n=" + form + "\n")), form);
        }
    }

    @Test
    void unicodeSpaceInListTypedAndScalarRefuses() {
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", List.of(1, 2)), "n", "raw:[1,\u20032]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[] {1}), "n", "raw:[B;1\u001C]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", (short) 64), "n", "raw:\u200364s"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", (short) 64), "n", "raw:64s\u001C"));
    }

    @Test
    void canonicalAsciiFormsUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "n", "raw:{a:1}"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "n", "raw:{ a : 1 }"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "n", "raw:{\ta\t:\t1\t}"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", List.of(1, 2)), "n", "raw:[1, 2]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[] {1}), "n", "raw:[B; 1 ]"));
        assertNull(CitRule.refusal(
                McPatcherProperties.parse(ARMOR + "nbt.n=raw:{ a : 1 }\n")));
    }
}
