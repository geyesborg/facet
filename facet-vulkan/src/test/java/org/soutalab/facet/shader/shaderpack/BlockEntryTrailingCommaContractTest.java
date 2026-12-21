package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * A trailing comma in a {@code block.properties} state-property or metadata
 * segment used to be discarded by {@code String.split} without a limit, so
 * {@code minecraft:stone:facing=north,} and {@code minecraft:stone:1,2,}
 * landed as genuine narrowed entries even though the neighbouring malformed
 * forms ({@code facing=}, {@code 1,,2}) refuse the whole entry. The empty
 * trailing segment now hits that same refusal
 * ({@link IllegalArgumentException}); {@code IdMap} already catches that per
 * entry, logs it and keeps the rest.
 */
class BlockEntryTrailingCommaContractTest {

    @Test
    void trailingCommaStateSegmentIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:facing=north,"));
        assertThrows(IllegalArgumentException.class,
                () -> BlockEntry.parse("minecraft:stone:variant=granite,facing=north,"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:facing=north,"));
    }

    @Test
    void trailingCommaMetaSegmentIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,2,"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:0,"));
    }

    @Test
    void validFormsAreUnchanged() {
        BlockEntry stone = BlockEntry.parse("minecraft:stone:variant=granite,facing=north");
        assertEquals(new NamespacedId("minecraft", "stone"), stone.getId());
        assertEquals(Map.of("variant", "granite", "facing", "north"), stone.getStateProperties());
        assertEquals(Set.of(1, 2), BlockEntry.parse("minecraft:stone:1,2").getMetas());
        assertEquals(new NamespacedId("minecraft", "dirt"), BlockEntry.parse("minecraft:dirt").getId());
    }
}
