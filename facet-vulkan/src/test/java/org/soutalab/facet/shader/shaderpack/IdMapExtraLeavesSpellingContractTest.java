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
 * The extra-leaves expansion matched the raw token {@code minecraft:leaves}
 * only, so spellings that {@link NamespacedId} normalises to the same block
 * — {@code Minecraft:Leaves}, bare {@code leaves}, {@code :leaves} — did not
 * gain the modded extra leaves, while the vanilla entry itself resolved.
 * The token check is now spelling-aware, still excluding
 * {@code leaves2}/{@code leaves_fence}.
 */
class IdMapExtraLeavesSpellingContractTest {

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
    void normalisedLeavesSpellingsExpand(@TempDir Path tempDir) throws IOException {
        IdMap.setExtraLeavesSupplier(() -> List.of(EXTRA_LEAF));
        Files.writeString(tempDir.resolve("block.properties"), """
                block.10=Minecraft:Leaves
                block.11=leaves
                block.12=:leaves:1
                block.13=MINECRAFT:LEAVES[variant=oak]
                block.14=minecraft:leaves2
                block.15=leaves_fence
                """, StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        for (int id : List.of(10, 11, 12, 13)) {
            assertTrue(entryIds(idMap.getBlockProperties().get(id)).contains("mymod:superleaves"),
                    "block." + id + " gains the extra leaves");
        }
        assertEquals(List.of("minecraft:leaves2"), entryIds(idMap.getBlockProperties().get(14)));
        assertEquals(List.of("minecraft:leaves_fence"), entryIds(idMap.getBlockProperties().get(15)));
    }
}
