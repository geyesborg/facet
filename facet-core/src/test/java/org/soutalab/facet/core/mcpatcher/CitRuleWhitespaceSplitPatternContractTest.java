package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code CitRule}'s two token-list sites ({@code tokens} for
 * {@code items=}/{@code enchantmentIDs=} and {@code listTokens} for
 * {@code damage=}/{@code stackSize=}) split on the one constant text
 * {@code \s+}, but each call went through {@code String.split}, which
 * recompiles that pattern every time a CIT rule is parsed. Both sites
 * now share one {@code static final Pattern} through
 * {@code splitWhitespace}; the split rulings are unchanged, including
 * the ASCII-only {@code \s} set (a non-breaking or em space stays
 * inside a token) and the limit-0 trailing-empty drop.
 */
class CitRuleWhitespaceSplitPatternContractTest {

    @Test
    void sharedPatternIsTheConstantWhitespaceText() {
        assertEquals("\\s+", CitRule.WHITESPACE_SPLIT_PATTERN.pattern());
        assertSame(CitRule.WHITESPACE_SPLIT_PATTERN, CitRule.WHITESPACE_SPLIT_PATTERN);
    }

    @Test
    void splitWhitespaceRulingsUnchanged() {
        assertEquals(List.of("stone"), CitRule.splitWhitespace("stone"));
        assertEquals(List.of("stone", "dirt", "sand"),
                CitRule.splitWhitespace("stone   dirt\tsand"));
        // Every ASCII \s member separates: space, tab, LF, VT, FF, CR.
        assertEquals(List.of("a", "b", "c", "d", "e", "f", "g"),
                CitRule.splitWhitespace("a b\tc\nd\u000Be\ff\rg"));
        // Limit-0 semantics, as String.split had: a leading run yields a
        // leading empty token, trailing empties are dropped. Callers
        // ASCII-trim first, so neither reaches a rule.
        assertEquals(List.of("", "a", "b"), CitRule.splitWhitespace(" a b "));
        assertEquals(List.of(""), CitRule.splitWhitespace(""));
        // \s is ASCII-only here: NBSP and em space do not separate.
        assertEquals(List.of("a\u00A0b"), CitRule.splitWhitespace("a\u00A0b"));
        assertEquals(List.of("a\u2003b"), CitRule.splitWhitespace("a\u2003b"));
    }

    @Test
    void itemsAndRangeListsParseAsBefore() {
        McPatcherProperties props = McPatcherProperties.parse(
                "items=minecraft:stone   minecraft:dirt\tminecraft:sand\n"
                        + "damage=0 2-4\n"
                        + "stackSize=1 16\n");
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:sand"),
                CitRule.itemsTokens(props));
        CitRule rule = CitRule.parse(props, "whitespace.properties");
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:sand"),
                rule.items());
        assertEquals(List.of(new CitRule.IntRange(0, 0), new CitRule.IntRange(2, 4)),
                rule.damageRanges());
        assertEquals(List.of(new CitRule.IntRange(1, 1), new CitRule.IntRange(16, 16)),
                rule.stackRanges());
        // Absent and blank lists stay empty.
        assertEquals(List.of(), CitRule.itemsTokens(McPatcherProperties.parse("type=item\n")));
        assertEquals(List.of(), CitRule.itemsTokens(McPatcherProperties.parse("items=   \n")));
    }
}
