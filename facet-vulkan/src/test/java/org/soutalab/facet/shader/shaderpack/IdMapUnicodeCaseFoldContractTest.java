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

/**
 * Pins ASCII-only recognition of the {@code item.}/{@code entity.} key
 * prefixes in the shaderpack id files: any ASCII case maps like the
 * canonical spelling, but a Unicode case-fold spelling (dotless-i
 * {@code ıtem.5}, {@code entıty.7}, written with the Properties
 * unicode escape) is a mistyped prefix and drops like
 * {@code BLOCKS.100} instead of installing as the known mapping.
 */
class IdMapUnicodeCaseFoldContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void unicodeFoldPrefixesStayDropped(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                \\u0131tem.5=minecraft:apple
                ITEM.6=minecraft:pear
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                ent\\u0131ty.7=minecraft:pig
                Entity.8=minecraft:cow
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertFalse(idMap.getItemIdMap().containsKey(new NamespacedId("minecraft", "apple")));
        assertEquals(6, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "pear")));
        assertFalse(idMap.getEntityIdMap().containsKey(new NamespacedId("minecraft", "pig")));
        assertEquals(8, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "cow")));
    }

    @Test
    void canonicalPrefixesStillMap(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.7=minecraft:pig
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "pig")));
    }
}
