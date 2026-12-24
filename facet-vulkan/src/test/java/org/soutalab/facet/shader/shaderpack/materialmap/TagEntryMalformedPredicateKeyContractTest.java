package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A malformed predicate refuses the whole tag entry instead of
 * installing a narrowing that is not the one written: an empty key
 * ({@code %logs:=y}) used to install a dead {@code ""=y} predicate no
 * state property can match, and a repeated key
 * ({@code axis=y:axis=z}, in any case) silently overwrote the first
 * narrowing with the second. The neighbouring malformed forms
 * ({@code axis=}, {@code axis=y,}, a trailing colon) already refuse
 * the entry, and {@code IdMap} logs and drops it.
 */
class TagEntryMalformedPredicateKeyContractTest {

    @Test
    void emptyPredicateKeyRefusesTheEntry() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:=y"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:=y"));
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%logs:axis=y:=z"));
    }

    @Test
    void repeatedPredicateKeyRefusesTheEntry() {
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%logs:axis=y:axis=z"));
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%logs:Axis=y:axis=z"));
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%forge:logs:axis=y:AXIS=z"));
    }

    @Test
    void validFormsAreUnchanged() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of()),
                TagEntry.parse("%logs"));
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "y")),
                TagEntry.parse("%forge:logs:axis=y"));
        // A comma lists alternate values for one key; that stays one predicate.
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of("axis", "y,z")),
                TagEntry.parse("%logs:axis=y,z"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"),
                        Map.of("axis", "y", "waterlogged", "false")),
                TagEntry.parse("%logs:axis=y:waterlogged=false"));
        // Neighbouring malformed forms still refuse.
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:axis="));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:axis=y,"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:"));
    }
}
