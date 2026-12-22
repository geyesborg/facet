package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The unquoted identifier list splits on ASCII {@code \s+}, but the quoted
 * path split on {@code Character.isWhitespace}, so a Unicode space separated
 * identifiers only when a quote appeared elsewhere in the value. Both paths
 * now use the same ASCII whitespace set; a quoted space still stays inside
 * its identifier.
 */
class IdMapUnicodeWhitespaceListContractTest {

    private static List<String> parse(String value) {
        return IdMap.parseIdentifierList(value, "block.properties", "block.1");
    }

    @Test
    void unicodeSpacesDoNotSeparateQuotedPathIdentifiers() {
        assertEquals(List.of("minecraft:stone\u2003minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u2003minecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone\u3000minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u3000minecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone\u2028minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u2028minecraft:dirt \"minecraft:glass\""));
    }

    @Test
    void unicodeAndControlSeparatorsMatchTheUnquotedPath() {
        assertEquals(List.of("minecraft:stone\u1680minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u1680minecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone\u001Cminecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u001Cminecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone\u00A0minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u00A0minecraft:dirt \"minecraft:glass\""));
    }

    @Test
    void canonicalAsciiWhitespaceAndQuotedSpacesAreUnchanged() {
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone minecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
                parse("\tminecraft:stone\r\nminecraft:dirt"));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u000B\fminecraft:dirt \"minecraft:glass\""));
        assertEquals(List.of("minecraft:stone block", "minecraft:dirt"),
                parse("\"minecraft:stone block\" minecraft:dirt"));
    }
}
