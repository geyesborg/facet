package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A legacy numeric id written with non-ASCII digits used to resolve
 * as canonical: {@code numericId} and {@code isNumericForm} gated on
 * {@code Character::isDigit} and {@code Integer.parseInt}, both of
 * which read Arabic-Indic, fullwidth and other Unicode digits, so
 * {@code matchBlocks=} + U+0662 U+0660 landed as the registry name
 * for id 20 and its signed/metadata forms refused by name as if
 * canonical. A control- or em-space-padded id already passes
 * through as a named token. ASCII digits only in those two seats;
 * plain, leading-zero, prefixed, named, signed, metadata and
 * overflow forms are unchanged.
 */
class LegacyNumericUnicodeDigitIdContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void unicodeDigitIdsPassThroughAsNamedTokens() {
        assertEquals(List.of("\u0662\u0660"), resolve("\u0662\u0660").tokens());
        assertEquals(List.of("\uFF12\uFF10"), resolve("\uFF12\uFF10").tokens());
        assertEquals(List.of("minecraft:\u0662\u0660"), resolve("minecraft:\u0662\u0660").tokens());
        assertEquals(List.of("2\u0660"), resolve("2\u0660").tokens());
        assertEquals(List.of("\u0968\u0966"), resolve("\u0968\u0966").tokens());
        assertNull(resolve("\u0662\u0660").refusedToken());
        assertNull(resolve("\uFF12\uFF10").refusedToken());
    }

    @Test
    void unicodeDigitSignedAndMetadataFormsAreNotCanonical() {
        assertEquals(List.of("-\u0662\u0660"), resolve("-\u0662\u0660").tokens());
        assertEquals(List.of("\u0662\u0660:5"), resolve("\u0662\u0660:5").tokens());
        assertEquals(List.of("20:\u0665"), resolve("20:\u0665").tokens());
        assertNull(resolve("\u0662\u0660:5").refusedToken());
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("020").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals(List.of("minecraft:block311"), resolve("311").tokens());
        assertEquals(List.of("glass"), resolve("glass").tokens());

        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
    }
}
