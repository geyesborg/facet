package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockRenderType;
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

/**
 * Pins any-case recognition of the {@code block.}/{@code item.}/
 * {@code entity.}/{@code layer.} key prefixes (and the layer type name)
 * in the shaderpack id files: {@code BLOCK.100=} must map like
 * {@code block.100=} instead of being silently dropped, the same way
 * alternate id spellings ({@code block.0100}) already parse as the
 * same id with the later line winning.
 */
class IdMapUppercasePrefixContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void uppercasePrefixesMapLikeCanonical(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                BLOCK.100=minecraft:stone
                LAYER.TRANSLUCENT=minecraft:glass
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                ITEM.5=minecraft:apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                Entity.7=minecraft:pig
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
        assertEquals(BlockRenderType.TRANSLUCENT,
                idMap.getBlockRenderTypeMap().get(new NamespacedId("minecraft", "glass")));
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "pig")));
    }

    @Test
    void canonicalControlAndLaterAlternateSpellingWins(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=minecraft:stone
                BLOCK.100=minecraft:dirt
                block.101=minecraft:gravel
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        // Same duplicate rule as block.0100: the later line wins wholly.
        assertEquals(List.of(new NamespacedId("minecraft", "dirt")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
        assertEquals(List.of(new NamespacedId("minecraft", "gravel")),
                idMap.getBlockProperties().get(101).stream().map(entry -> entry.getId()).toList());
    }

    @Test
    void unknownPrefixAndInvalidTypeStayDropped(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                BLOCKS.100=minecraft:stone
                LAYER.BOGUS=minecraft:glass
                BLOCK.abc=minecraft:dirt
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertFalse(idMap.getBlockProperties().containsKey(100));
        assertFalse(idMap.getBlockRenderTypeMap().containsKey(new NamespacedId("minecraft", "glass")));
    }
}
