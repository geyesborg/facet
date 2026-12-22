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

/**
 * A signed-zero material id ({@code block.-0}) is garbled, like the
 * signed-zero CIT/CTM/Mob values: {@code Integer.parseInt} lands it as
 * id 0 and the negative-id refusal (which reads the parsed value)
 * never sees it, so the line installed a mapping the pack did not
 * write. Plain {@code block.0} and the deliberate {@code block.+100}
 * alternate spelling keep working.
 */
class IdMapSignedZeroContractTest {

    private static ShaderPackOptions emptyOptions(Path root) {
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of()), Map.of());
    }

    private static IdMap load(Path tempDir) {
        return new IdMap(tempDir, emptyOptions(tempDir),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void signedZeroIdsAreRefused(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.-0=minecraft:stone
                block.-00=minecraft:dirt
                block.100=minecraft:gravel
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.-0=minecraft:apple
                item.5=minecraft:golden_apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.-0=minecraft:zombie
                entity.7=minecraft:skeleton
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertFalse(idMap.getBlockProperties().containsKey(0));
        assertTrue(idMap.getBlockProperties().containsKey(100));
        assertFalse(idMap.getItemIdMap().containsKey(new NamespacedId("minecraft", "apple")));
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "golden_apple")));
        assertFalse(idMap.getEntityIdMap().containsKey(new NamespacedId("minecraft", "zombie")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "skeleton")));
    }

    @Test
    void plainZeroAndPlusSpellingAreUnchanged(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.0=minecraft:stone
                block.+101=minecraft:dirt
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"),
                "item.0=minecraft:apple\n", StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertTrue(idMap.getBlockProperties().containsKey(0));
        assertTrue(idMap.getBlockProperties().containsKey(101));
        assertEquals(0, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
    }
}
