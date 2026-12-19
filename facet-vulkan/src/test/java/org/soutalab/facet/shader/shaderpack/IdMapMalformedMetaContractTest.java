package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;


import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;


/**
 * A non-integer metadata segment in a {@code block.properties} entry used to
 * be warn-skipped, leaving the metadata set empty - which downstream means
 * "any metadata", so {@code minecraft:stone:garbage} mapped every variant of
 * stone instead of none. The entry is now refused
 * ({@link IllegalArgumentException}), like a malformed state property;
 * {@code IdMap} already catches that per entry and keeps the rest (pinned
 * by {@code IdMapMalformedStatePredicateContractTest}).
 */
class IdMapMalformedMetaContractTest {

    @Test
    void malformedMetaSegmentIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:garbage"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,garbage"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,,2"));
    }

    @Test
    void validMetaFormsAreUnchanged() {
        assertEquals(java.util.Set.of(1, 2), BlockEntry.parse("minecraft:stone:1,2").getMetas());
        assertEquals(new NamespacedId("minecraft", "stone"), BlockEntry.parse("minecraft:stone:0").getId());
        assertEquals(new NamespacedId("minecraft", "dirt"), BlockEntry.parse("minecraft:dirt").getId());
    }

}
