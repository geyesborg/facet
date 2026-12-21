package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.TagEntry;

/**
 * A trailing colon in a material tag used to be discarded by
 * {@code String.split} without a limit, so {@code %minecraft:logs:} landed
 * as the tag widened to every member and {@code %logs:axis=y:} landed as a
 * genuine narrowed tag, even though the neighbouring malformed predicates
 * ({@code axis}, {@code axis=}) refuse the whole entry. The empty trailing
 * field now hits that same refusal ({@link IllegalArgumentException});
 * {@code IdMap} already catches that per entry, logs it and keeps the rest.
 */
class TagEntryTrailingColonContractTest {

    @Test
    void trailingColonTagIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%minecraft:logs:"));
    }

    @Test
    void trailingColonAfterPredicateIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:axis=y:"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%minecraft:logs:axis=y:"));
    }

    @Test
    void validFormsAreUnchanged() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of()),
                TagEntry.parse("%logs"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of()),
                TagEntry.parse("%minecraft:logs"));
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "y")),
                TagEntry.parse("%forge:logs:axis=y"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of("axis", "y")),
                TagEntry.parse("%logs:axis=y"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), Map.of()),
                TagEntry.parse("%:logs"));
    }
}
