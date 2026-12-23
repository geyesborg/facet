package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A legacy numeric id behind a Kelvin-sign namespace used to resolve
 * as canonical: {@code numericId} and {@code isNumericForm}
 * lower-cased the whole token with {@code String.toLowerCase}, which
 * folds the Kelvin sign (U+212A) to {@code k}, so
 * {@code minecraf\u212a:20} landed as the registry name for id 20 and
 * its signed/metadata forms refused by name as if canonical. Any
 * other differing namespace already passes through as a named token.
 * ASCII-only lowercasing in those two seats; an ASCII any-case
 * {@code MINECRAFT:} prefix and the plain, signed, metadata and
 * overflow forms are unchanged.
 */
class LegacyNumericKelvinPrefixContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void kelvinPrefixPassesThroughAsNamedToken() {
        assertEquals(List.of("minecraf\u212a:20"), resolve("minecraf\u212a:20").tokens());
        assertEquals(List.of("MINECRAF\u212a:20"), resolve("MINECRAF\u212a:20").tokens());
        assertEquals(List.of("minecraf\u212a:311"), resolve("minecraf\u212a:311").tokens());
        assertNull(resolve("minecraf\u212a:20").refusedToken());
    }

    @Test
    void kelvinSignedAndMetadataFormsAreNotCanonical() {
        assertEquals(List.of("-minecraf\u212a:20"), resolve("-minecraf\u212a:20").tokens());
        assertEquals(List.of("minecraf\u212a:20:5"), resolve("minecraf\u212a:20:5").tokens());
        assertNull(resolve("minecraf\u212a:20:5").refusedToken());
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("MINECRAFT:20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("Minecraft:20").tokens());
        assertEquals(List.of("glass"), resolve("glass").tokens());
        assertEquals(List.of("other:20"), resolve("other:20").tokens());

        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("minecraft:20:5", resolve("minecraft:20:5").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
    }
}
