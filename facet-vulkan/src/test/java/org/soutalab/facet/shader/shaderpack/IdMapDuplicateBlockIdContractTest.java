package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdMapDuplicateBlockIdContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void alternateSpellingDuplicateKeepsOnlyLaterLineEntriesAndTags(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=%minecraft:logs minecraft:oak_log
                block.0100=minecraft:stone
                block.101=minecraft:dirt
                block.+101=%minecraft:planks
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        // The duplicate is warned about in the log; the later line wins wholly,
        // so the overwritten line's tag entry does not survive beside stone.
        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
        assertFalse(idMap.getTagEntries().containsKey(100));

        // Reverse order: a later tag-only line replaces the earlier entries too.
        assertTrue(idMap.getBlockProperties().get(101).isEmpty());
        assertEquals(List.of(new NamespacedId("minecraft", "planks")),
                idMap.getTagEntries().get(101).stream().map(tag -> tag.id()).toList());
    }

    @Test
    void singleCanonicalLineKeepsEntriesAndTags(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=%minecraft:logs minecraft:stone
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
        assertEquals(List.of(new NamespacedId("minecraft", "logs")),
                idMap.getTagEntries().get(100).stream().map(tag -> tag.id()).toList());
    }
}
