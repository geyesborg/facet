package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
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

/**
 * Both modern thrown-potion entities are the one 1.12.2 {@code potion}
 * entity, so a pack naming {@code splash_potion} or
 * {@code lingering_potion} in entity.properties (the Iris spellings)
 * mapped nothing while the runtime lookup only asks for
 * {@code potion}. They collapse onto it like bed colours onto
 * {@code bed}; an explicit {@code potion} entry still wins.
 */
class EntityPotionRenameContractTest {

    private static BlockRenderingSettings settings(Path tempDir, String entityProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("entity.properties"), entityProperties,
                StandardCharsets.UTF_8);
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void splashPotionResolvesToTheRuntimePotionEntity(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:splash_potion
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("potion")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void lingeringPotionResolvesToTheRuntimePotionEntity(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.11=minecraft:lingering_potion
                """);

        assertEquals(11, settings.resolveEntityId(id("potion")));
    }

    @Test
    void explicitPotionEntryWinsOverTheModernAliases(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:splash_potion
                entity.20=minecraft:potion
                """);

        assertEquals(20, settings.resolveEntityId(id("potion")));
    }
}
