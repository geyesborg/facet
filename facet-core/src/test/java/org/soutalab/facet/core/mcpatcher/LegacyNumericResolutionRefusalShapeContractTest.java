package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code LegacyNumericIdResolver.Resolution} is exclusive by contract:
 * either the rewritten tokens, or the first refused token with an empty
 * list. The scanner branches on {@code refusedToken} alone - non-null
 * skips the file and discards the tokens, null installs them - so a
 * directly built refusal still carrying tokens filed a result no reader
 * could answer consistently, and a blank refused token named nothing
 * for the refusal message. The record now refuses both shapes where it
 * freezes; every shape {@code resolve()} itself produces stays legal.
 */
class LegacyNumericResolutionRefusalShapeContractTest {

    private static final LegacyNumericIdResolver REGISTRY = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) {
            return id == 20 ? "minecraft:glass" : null;
        }

        @Override public String itemName(int id) {
            return null;
        }
    };

    @Test
    void refusalCarryingTokensRefusesByName() {
        var thrown = assertThrows(IllegalArgumentException.class,
                () -> new LegacyNumericIdResolver.Resolution(
                        List.of("minecraft:glass"), "20:5"));
        assertTrue(thrown.getMessage().contains("20:5"), thrown.getMessage());
    }

    @Test
    void blankRefusedTokenRefuses() {
        assertThrows(IllegalArgumentException.class,
                () -> new LegacyNumericIdResolver.Resolution(List.of(), ""));
        assertThrows(IllegalArgumentException.class,
                () -> new LegacyNumericIdResolver.Resolution(List.of(), "   "));
    }

    @Test
    void everyResolveShapeStaysLegal() {
        var success = new LegacyNumericIdResolver.Resolution(
                List.of("minecraft:glass"), null);
        assertEquals(List.of("minecraft:glass"), success.tokens());
        assertNull(success.refusedToken());

        var empty = new LegacyNumericIdResolver.Resolution(List.of(), null);
        assertEquals(List.of(), empty.tokens());
        assertNull(empty.refusedToken());

        var refusal = new LegacyNumericIdResolver.Resolution(List.of(), "20:5");
        assertEquals(List.of(), refusal.tokens());
        assertEquals("20:5", refusal.refusedToken());
    }

    @Test
    void resolvePathKeepsItsShapes() {
        var resolved = LegacyNumericIdResolver.resolve(
                List.of("20", "minecraft:wool"), false, REGISTRY);
        assertEquals(List.of("minecraft:glass", "minecraft:wool"), resolved.tokens());
        assertNull(resolved.refusedToken());

        var refused = LegacyNumericIdResolver.resolve(
                List.of("20", "20:5"), false, REGISTRY);
        assertEquals(List.of(), refused.tokens());
        assertEquals("20:5", refused.refusedToken());
    }
}
