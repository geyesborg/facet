package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The unquoted identifier list used to split on {@code \s+} and drop the
 * empty parts; it now scans for the maximal non-whitespace runs in place.
 * The runs, their order and the ASCII-only separator set are unchanged:
 * leading, trailing and repeated separators yield no empty identifiers,
 * and a Unicode space stays inside its identifier.
 */
class IdMapIdentifierListScanContractTest {

    private static List<String> parse(String value) {
        return IdMap.parseIdentifierList(value, "block.properties", "block.1");
    }

    @Test
    void emptyAndAllWhitespaceValuesYieldNoIdentifiers() {
        assertEquals(List.of(), parse(""));
        assertEquals(List.of(), parse(" "));
        assertEquals(List.of(), parse(" \t\n\u000B\f\r "));
    }

    @Test
    void leadingTrailingAndRepeatedSeparatorsYieldNoEmpties() {
        assertEquals(List.of("minecraft:stone"), parse("minecraft:stone"));
        assertEquals(List.of("minecraft:stone"), parse("  minecraft:stone  "));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:glass"),
                parse(" minecraft:stone   minecraft:dirt\t\tminecraft:glass "));
    }

    @Test
    void everyAsciiWhitespaceSeparates() {
        assertEquals(List.of("a", "b", "c", "d", "e", "f", "g"),
                parse("a b\tc\nd\u000Be\ff\rg"));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
                parse("\tminecraft:stone\r\nminecraft:dirt"));
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
                parse("minecraft:stone\u000B\fminecraft:dirt"));
    }

    @Test
    void unicodeSpacesStayInsideTheIdentifier() {
        assertEquals(List.of("minecraft:stone\u2003minecraft:dirt"),
                parse("minecraft:stone\u2003minecraft:dirt"));
        assertEquals(List.of("minecraft:stone\u00A0minecraft:dirt", "minecraft:glass"),
                parse("minecraft:stone\u00A0minecraft:dirt minecraft:glass"));
    }
}
