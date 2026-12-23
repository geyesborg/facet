package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A legacy numeric id with metadata folded in refuses by name
 * ({@code 20:5}), but the same form with a further numeric segment
 * ({@code 20:5:6}) used to pass through as a named token and install
 * dead: {@code isNumericForm} returned false for more than two
 * segments before checking any of them. Extra numeric segments are
 * the same folded form with more folded in, so they refuse by name
 * too; a non-numeric segment keeps the named-token reading, and
 * canonical, signed, plain-metadata and overflow forms are unchanged.
 */
class LegacyNumericExtraSegmentContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void extraNumericSegmentsRefuseByName() {
        assertEquals("20:5:6", resolve("20:5:6").refusedToken());
        assertEquals("minecraft:20:5:6", resolve("minecraft:20:5:6").refusedToken());
        assertEquals("+20:5:6", resolve("+20:5:6").refusedToken());
        assertEquals("20:+5:-6", resolve("20:+5:-6").refusedToken());
        assertEquals(List.of(), resolve("20:5:6").tokens());
    }

    @Test
    void namedNeighbourFormsAreUnchanged() {
        assertEquals(List.of("20:foo"), resolve("20:foo").tokens());
        assertEquals(List.of("20:5:foo"), resolve("20:5:foo").tokens());
        assertEquals(List.of("20:"), resolve("20:").tokens());
        assertEquals(List.of("modid:20"), resolve("modid:20").tokens());
        assertEquals(List.of("modid:20:6"), resolve("modid:20:6").tokens());
        assertEquals(List.of("minecraft:glass"), resolve("minecraft:glass").tokens());
        assertNull(resolve("20:foo").refusedToken());
    }

    @Test
    void validAndAlreadyRefusedFormsAreUnchanged() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("020").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
    }
}
