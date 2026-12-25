package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code LegacyNumericIdResolver.Resolution} freezes its tokens in the
 * record itself. {@code resolve()} already copied its working list, but
 * the record is public (a nested type of the interface), so a direct
 * caller retained its live list and {@code tokens()} handed that same
 * mutable table back out — producer or holder writes after construction
 * moved the result the scanner installs from. The compact constructor
 * now copies, keeping token order and refusing a null list or token at
 * construction; the {@code resolve()} path copies exactly once, at the
 * same point as before.
 */
class LegacyNumericResolutionFrozenTableContractTest {

    private static final LegacyNumericIdResolver REGISTRY = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) {
            return id == 20 ? "minecraft:glass" : null;
        }

        @Override public String itemName(int id) {
            return null;
        }
    };

    @Test
    void directConstructionFreezesTheProducersList() {
        List<String> tokens = new ArrayList<>(List.of("minecraft:glass", "minecraft:wool"));
        var resolution = new LegacyNumericIdResolver.Resolution(tokens, null);
        tokens.add("late");
        tokens.set(0, "rewritten");
        assertEquals(List.of("minecraft:glass", "minecraft:wool"), resolution.tokens());
        assertNull(resolution.refusedToken());
    }

    @Test
    void accessorHandsOutAFrozenTable() {
        var resolution = new LegacyNumericIdResolver.Resolution(
                new ArrayList<>(List.of("minecraft:glass")), null);
        assertThrows(UnsupportedOperationException.class,
                () -> resolution.tokens().add("late"));
        assertThrows(UnsupportedOperationException.class,
                () -> resolution.tokens().set(0, "rewritten"));
        assertThrows(UnsupportedOperationException.class,
                () -> resolution.tokens().remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> resolution.tokens().clear());
    }

    @Test
    void nullListOrTokenRefusesAtConstruction() {
        assertThrows(NullPointerException.class,
                () -> new LegacyNumericIdResolver.Resolution(null, null));
        List<String> withNull = new ArrayList<>();
        withNull.add("minecraft:glass");
        withNull.add(null);
        assertThrows(NullPointerException.class,
                () -> new LegacyNumericIdResolver.Resolution(withNull, null));
    }

    @Test
    void resolvePathKeepsContentOrderAndRefusalShape() {
        var resolved = LegacyNumericIdResolver.resolve(
                List.of("20", "minecraft:wool"), false, REGISTRY);
        assertEquals(List.of("minecraft:glass", "minecraft:wool"), resolved.tokens());
        assertNull(resolved.refusedToken());
        assertThrows(UnsupportedOperationException.class,
                () -> resolved.tokens().add("late"));

        var refused = LegacyNumericIdResolver.resolve(
                List.of("20", "20:5"), false, REGISTRY);
        assertEquals(List.of(), refused.tokens());
        assertEquals("20:5", refused.refusedToken());
    }
}
