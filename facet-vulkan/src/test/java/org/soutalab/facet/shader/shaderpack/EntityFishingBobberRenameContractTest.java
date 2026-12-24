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
 * The fishing bobber was renamed in 1.13: the 1.12.2 registry name is
 * {@code fishing_hook}, so a pack naming the modern
 * {@code fishing_bobber} in entity.properties (the Iris spelling)
 * mapped nothing while the runtime lookup only asks for
 * {@code fishing_hook}. It was the one 1.13 entity rename missing
 * from the flattening table beside snow_golem, firework_rocket and
 * experience_orb; an explicit {@code fishing_hook} entry still wins.
 */
class EntityFishingBobberRenameContractTest {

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
    void fishingBobberResolvesToTheRuntimeFishingHookEntity(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:fishing_bobber
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("fishing_hook")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitFishingHookEntryWinsOverTheModernAlias(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:fishing_bobber
                entity.20=minecraft:fishing_hook
                """);

        assertEquals(20, settings.resolveEntityId(id("fishing_hook")));
    }
}
