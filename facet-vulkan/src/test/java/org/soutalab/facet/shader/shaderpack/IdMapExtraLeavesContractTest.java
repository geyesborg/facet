package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The extra-leaves expansion in {@code IdMap.parseBlockMap} used to be a bare
 * substring check ({@code value.contains("minecraft:leaves")}), so a line naming
 * {@code minecraft:leaves2} - a different block - also received every extra leaf
 * the supplier offers. The expansion now applies only to a token that names
 * {@code minecraft:leaves} itself, with or without a meta/state/NBT suffix.
 */
class IdMapExtraLeavesContractTest {

    private static final NamespacedId EXTRA_LEAF = new NamespacedId("mymod", "superleaves");

    @AfterEach
    void resetExtraLeaves() {
        IdMap.setExtraLeavesSupplier(null);
    }

    private static List<String> entryIds(List<BlockEntry> entries) {
        return entries.stream()
                .map(e -> e.getId().getNamespace() + ":" + e.getId().getName())
                .collect(Collectors.toList());
    }

    @Test
    void leaves2DoesNotTriggerTheExtraLeavesExpansion(@TempDir Path tempDir) throws IOException {
        IdMap.setExtraLeavesSupplier(() -> List.of(EXTRA_LEAF));
        Files.writeString(tempDir.resolve("block.properties"),
                "block.10=minecraft:leaves2\n", StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        assertEquals(List.of("minecraft:leaves2"), entryIds(idMap.getBlockProperties().get(10)),
                "a different block that merely begins with minecraft:leaves gets no extra leaves");
    }

    @Test
    void vanillaLeavesStillExpands(@TempDir Path tempDir) throws IOException {
        IdMap.setExtraLeavesSupplier(() -> List.of(EXTRA_LEAF));
        Files.writeString(tempDir.resolve("block.properties"), """
                block.11=minecraft:leaves
                block.12=minecraft:leaves:variant=oak
                block.13=minecraft:leaves_fence
                """, StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        assertTrue(entryIds(idMap.getBlockProperties().get(11)).contains("mymod:superleaves"),
                "the bare minecraft:leaves entry gains the extra leaves");
        assertTrue(entryIds(idMap.getBlockProperties().get(12)).contains("mymod:superleaves"),
                "a state-qualified minecraft:leaves keeps expanding as before");
        assertEquals(List.of("minecraft:leaves_fence"), entryIds(idMap.getBlockProperties().get(13)),
                "an unrelated leaves-prefixed block does not expand");
    }
}
