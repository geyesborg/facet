package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryContractTest {
    @Test
    void bareTagUsesMinecraftNamespace() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", "leaves"), Map.of()), TagEntry.parse("leaves"));
    }

    @Test
    void namespacedTagAcceptsPercentPrefix() {
        assertEquals(new TagEntry(new NamespacedId("forge", "ores/tin"), Map.of()),
            TagEntry.parse("%forge:ores/tin"));
    }

    @Test
    void predicatesFollowEitherIdentifierForm() {
        Map<String, String> predicates = Map.of("axis", "y", "waterlogged", "false");
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), predicates),
            TagEntry.parse("%forge:logs:axis=y:waterlogged=false"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), predicates),
            TagEntry.parse("%logs:axis=y:waterlogged=false"));
    }

    @Test
    void malformedPredicatesDoNotDiscardValidNeighbors() {
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "y", "waterlogged", "false")),
            TagEntry.parse("forge:logs:axis=y:broken:value=:too=many=parts:waterlogged=false"));
    }

    @Test
    void emptyEntryIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse(""));
    }
}
