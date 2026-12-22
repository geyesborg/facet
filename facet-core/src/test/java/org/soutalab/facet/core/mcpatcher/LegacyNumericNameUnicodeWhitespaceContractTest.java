package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Name whitespace is ASCII: a Unicode-whitespace/FS-GS-RS-US-only
 * registry name is a literal name, not a blank one. Only an
 * ASCII-blank name refuses the numeric token; {@code String.isBlank}
 * also reads the Unicode/control forms as blank, so such a name
 * refused the token by name instead of passing through literally
 * (which then misses like any other differing name).
 */
class LegacyNumericNameUnicodeWhitespaceContractTest {

    private static LegacyNumericIdResolver.Resolution resolve(String registryName) {
        LegacyNumericIdResolver resolver = new LegacyNumericIdResolver() {
            @Override public String blockName(int id) { return registryName; }
            @Override public String itemName(int id) { return registryName; }
        };
        return LegacyNumericIdResolver.resolve(List.of("20"), false, resolver);
    }

    @Test
    void unicodeWhitespaceOnlyNamesAreLiteralNotBlank() {
        assertEquals(List.of("\u2003"), resolve("\u2003").tokens());
        assertEquals(List.of("\u001c"), resolve("\u001c").tokens());
        assertEquals(List.of("\u001f"), resolve("\u001f").tokens());
        assertNull(resolve("\u2003").refusedToken());
    }

    @Test
    void asciiBlankAndCanonicalNamesAreUnchanged() {
        assertEquals(List.of("minecraft:stone"), resolve("minecraft:stone").tokens());
        assertEquals(List.of(" minecraft:stone "), resolve(" minecraft:stone ").tokens());
        assertEquals(List.of("\u00a0"), resolve("\u00a0").tokens());
        assertEquals("20", resolve(null).refusedToken());
        assertEquals("20", resolve("").refusedToken());
        assertEquals("20", resolve("  \t\u000b\f").refusedToken());
    }
}
