package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * A trailing colon in a {@code block.properties} entry used to be discarded
 * by {@code String.split} without a limit, so {@code minecraft:stone:}
 * landed widened to every meta/state and
 * {@code minecraft:stone:facing=north:} landed as a genuine narrowed entry,
 * even though the neighbouring malformed forms
 * ({@code minecraft:stone::facing=north}, {@code stone:facing=}) refuse the
 * whole entry. The empty trailing field now hits that same refusal
 * ({@link IllegalArgumentException}); {@code IdMap} already catches that per
 * entry, logs it and keeps the rest.
 */
class BlockEntryTrailingColonContractTest {

    @Test
    void trailingColonEntryIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:"));
    }

    @Test
    void trailingColonAfterNarrowingIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:1:"));
        assertThrows(IllegalArgumentException.class,
                () -> BlockEntry.parse("minecraft:stone:facing=north:"));
    }

    @Test
    void validFormsAreUnchanged() {
        assertEquals(new NamespacedId("minecraft", "stone"), BlockEntry.parse("stone").getId());
        assertEquals(new NamespacedId("minecraft", "dirt"), BlockEntry.parse("minecraft:dirt").getId());
        assertEquals(Set.of(1, 2), BlockEntry.parse("minecraft:stone:1,2").getMetas());
        BlockEntry stone = BlockEntry.parse("minecraft:stone:variant=granite,facing=north");
        assertEquals(new NamespacedId("minecraft", "stone"), stone.getId());
        assertEquals(Map.of("variant", "granite", "facing", "north"), stone.getStateProperties());
    }
}
