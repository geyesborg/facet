package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed legacy numeric id used to pass through as a named
 * token and install dead: {@code numericId} requires plain digits
 * and {@code isNumericForm} stripped a leading {@code -} (so
 * {@code -20} refuses by name) but not a leading {@code +}, so
 * {@code matchBlocks=+20} and {@code minecraft:+20} named no
 * registry entry yet were never refused. Signed ids and signed
 * folded metadata must refuse by name like the negative and
 * plain metadata forms; canonical, leading-zero, named and
 * overflow forms are unchanged.
 */
class LegacyNumericPlusSignedIdContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void plusSignedIdsRefuseByName() {
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("minecraft:+20", resolve("minecraft:+20").refusedToken());
        assertEquals("+0", resolve("+0").refusedToken());
        assertEquals(List.of(), resolve("+20").tokens());
    }

    @Test
    void signedFoldedMetadataRefusesByName() {
        assertEquals("+20:5", resolve("+20:5").refusedToken());
        assertEquals("20:+5", resolve("20:+5").refusedToken());
        assertEquals("20:-5", resolve("20:-5").refusedToken());
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("020").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals(List.of("glass"), resolve("glass").tokens());
        assertEquals(List.of("minecraft:glass"), resolve("minecraft:glass").tokens());
        assertEquals(List.of("modid:20"), resolve("modid:20").tokens());
        assertNull(resolve("20").refusedToken());

        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
    }
}
