package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code CtmRule.tokens} splits every token-list key
 * ({@code tiles=}/{@code weights=}/{@code connect=}/
 * {@code matchTiles=}/{@code matchBlocks=}/{@code faces=}/
 * {@code biomes=}/{@code heights=}, plus the scanner's
 * {@code tiles=}/{@code metadata=} reads) on the one constant text
 * {@code \s+}, but each call went through {@code String.split}, which
 * recompiles that pattern every time a CTM rule is parsed, and
 * ASCII-trimmed the value twice. It now shares one
 * {@code static final Pattern} through {@code splitWhitespace} over a
 * single trim; the split rulings are unchanged, including the
 * ASCII-only {@code \s} set (a non-breaking or em space stays inside
 * a token) and the limit-0 trailing-empty drop.
 */
class CtmRuleWhitespaceSplitPatternContractTest {

    @Test
    void sharedPatternIsTheConstantWhitespaceText() {
        assertEquals("\\s+", CtmRule.WHITESPACE_SPLIT_PATTERN.pattern());
        assertSame(CtmRule.WHITESPACE_SPLIT_PATTERN, CtmRule.WHITESPACE_SPLIT_PATTERN);
    }

    @Test
    void splitWhitespaceRulingsUnchanged() {
        assertEquals(List.of("stone"), CtmRule.splitWhitespace("stone"));
        assertEquals(List.of("stone", "dirt", "sand"),
                CtmRule.splitWhitespace("stone   dirt\tsand"));
        // Every ASCII \s member separates: space, tab, LF, VT, FF, CR.
        assertEquals(List.of("a", "b", "c", "d", "e", "f", "g"),
                CtmRule.splitWhitespace("a b\tc\nd\u000Be\ff\rg"));
        // Limit-0 semantics, as String.split had: a leading run yields a
        // leading empty token, trailing empties are dropped. tokens()
        // ASCII-trims first, so neither reaches a rule.
        assertEquals(List.of("", "a", "b"), CtmRule.splitWhitespace(" a b "));
        assertEquals(List.of(""), CtmRule.splitWhitespace(""));
        // \s is ASCII-only here: NBSP and em space do not separate.
        assertEquals(List.of("a\u00A0b"), CtmRule.splitWhitespace("a\u00A0b"));
        assertEquals(List.of("a\u2003b"), CtmRule.splitWhitespace("a\u2003b"));
    }

    @Test
    void tokensParseAsBefore() {
        McPatcherProperties props = McPatcherProperties.parse(
                "tiles=0   1\t2\n"
                        + "matchBlocks=minecraft:stone  minecraft:dirt\n"
                        + "faces=top bottom\n");
        assertEquals(List.of("0", "1", "2"), CtmRule.tokens(props, "tiles"));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
                CtmRule.tokens(props, "matchBlocks"));
        assertEquals(List.of("top", "bottom"), CtmRule.tokens(props, "faces"));
        // Absent and blank lists stay empty.
        assertEquals(List.of(), CtmRule.tokens(props, "biomes"));
        assertEquals(List.of(), CtmRule.tokens(
                McPatcherProperties.parse("tiles=   \n"), "tiles"));
        // A non-breaking space is content, not a separator, end to end.
        assertEquals(List.of("a\u00A0b"), CtmRule.tokens(
                McPatcherProperties.parse("tiles=a\u00A0b\n"), "tiles"));
    }
}
