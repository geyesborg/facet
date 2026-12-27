package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A bracket identifier list with no double quote and no backslash is
 * read as verbatim token runs: bracket depth and single-quoted
 * literals inside brackets hold a token together, and the bracket
 * text is kept exactly. Values carrying a double quote or a
 * backslash keep the stripping/escape reading.
 */
class IdMapBracketVerbatimListContractTest {

    private static List<String> parse(String value) {
        return IdMap.parseIdentifierList(value, "item.properties", "item.5");
    }

    @Test
    void bracketTokensAreKeptVerbatim() {
        assertEquals(List.of("minecraft:stick[nbt.display.Name='My Stick']", "minecraft:stone"),
                parse("minecraft:stick[nbt.display.Name='My Stick'] minecraft:stone"));
        assertEquals(List.of("minecraft:stick[nbt.a=1, nbt.b=2]", "minecraft:dirt"),
                parse("  minecraft:stick[nbt.a=1, nbt.b=2]\tminecraft:dirt  "));
        assertEquals(List.of("minecraft:stick[nbt.a=[1, 2]]"),
                parse("minecraft:stick[nbt.a=[1, 2]]"));
    }

    @Test
    void singleQuoteAndBracketEdgesRuleAsBefore() {
        // A single quote only opens a literal after '=' inside a
        // bracket; brackets inside that literal move no depth.
        assertEquals(List.of("a[b='x] y']", "c"), parse("a[b='x] y'] c"));
        assertEquals(List.of("a[b='x y] c"), parse("a[b='x y] c"));
        // An apostrophe not after '=' opens nothing, so the space
        // after the closing bracket still separates.
        assertEquals(List.of("a[b=don't]", "c"), parse("a[b=don't] c"));
        // Unclosed bracket and stray closing bracket stay verbatim.
        assertEquals(List.of("a[b c"), parse("a[b c"));
        assertEquals(List.of("a]b", "c"), parse("a]b c"));
        assertEquals(List.of("[ ]", "c"), parse("[ ] c"));
        assertEquals(List.of(), parse("   "));
    }

    @Test
    void quotedAndEscapedValuesKeepTheStrippingReading() {
        assertEquals(List.of("minecraft:stone block", "minecraft:dirt"),
                parse("\"minecraft:stone block\" minecraft:dirt"));
        assertEquals(List.of("a b", "c"), parse("\"a\\ b\" c"));
        // No quote and no bracket: the plain whitespace reading,
        // backslash kept as an ordinary character.
        assertEquals(List.of("a\\", "b", "c"), parse("a\\ b c"));
        assertEquals(List.of("a[b='x y']"), parse("a[b='x y']"));
        assertEquals(List.of("a[b\\] c]"), parse("a[b\\] c]"));
    }
}
