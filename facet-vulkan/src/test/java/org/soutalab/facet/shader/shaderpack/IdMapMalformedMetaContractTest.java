package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A non-integer metadata segment in a {@code block.properties} entry used to
 * be warn-skipped, leaving the metadata set empty - which downstream means
 * "any metadata", so {@code minecraft:stone:garbage} mapped every variant of
 * stone instead of none. The entry is now refused
 * ({@link IllegalArgumentException}), like a malformed state property;
 * {@code IdMap} already catches that per entry and keeps the rest.
 */
class IdMapMalformedMetaContractTest {

    @Test
    void malformedMetaSegmentIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:garbage"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,garbage"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:1,,2"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:garbage"));
    }

    @Test
    void validMetaFormsAreUnchanged() {
        assertEquals(java.util.Set.of(1, 2), BlockEntry.parse("minecraft:stone:1,2").getMetas());
        assertEquals(new NamespacedId("minecraft", "stone"), BlockEntry.parse("minecraft:stone:0").getId());
        assertEquals(new NamespacedId("minecraft", "dirt"), BlockEntry.parse("minecraft:dirt").getId());
    }

    @Test
    void idMapDropsOnlyTheBadEntryAndKeepsTheRestOfTheFile(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=minecraft:stone:garbage minecraft:dirt
                block.101=minecraft:gravel
                """, StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        List<BlockEntry> line100 = idMap.getBlockProperties().get(100);
        assertEquals(1, line100.size(), "only the well-formed entry of the line survives");
        assertEquals(new NamespacedId("minecraft", "dirt"), line100.get(0).getId());
        assertTrue(idMap.getBlockProperties().containsKey(101), "the next line is unaffected");
    }
}
