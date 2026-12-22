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
 * Modern entity names whose 1.12.2 registry name differs resolve through
 * entity.properties: snow_golem/iron_golem/zombified_piglin/
 * command_block_minecart were missing from the flattening table, so those
 * entries were dead while neighbouring renames (ender_crystal and friends)
 * resolved. An explicit legacy-name entry still wins over the alias.
 */
class EntityModernRenameContractTest {

    private static BlockRenderingSettings settings(Path tempDir, Map<String, String> files)
            throws IOException {
        for (var file : files.entrySet()) {
            Files.writeString(tempDir.resolve(file.getKey()), file.getValue(),
                    StandardCharsets.UTF_8);
        }
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void modernNamesResolveToTheirRuntimeEntities(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("entity.properties", """
                entity.10=minecraft:snow_golem
                entity.11=minecraft:iron_golem
                entity.12=minecraft:zombified_piglin
                entity.13=minecraft:command_block_minecart
                entity.14=minecraft:zombie
                """));

        assertEquals(10, settings.resolveEntityId(id("snowman")));
        assertEquals(11, settings.resolveEntityId(id("villager_golem")));
        assertEquals(12, settings.resolveEntityId(id("zombie_pigman")));
        assertEquals(13, settings.resolveEntityId(id("commandblock_minecart")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitLegacyNameWinsOverTheModernAlias(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("entity.properties", """
                entity.10=minecraft:snow_golem
                entity.20=minecraft:snowman
                """));

        assertEquals(20, settings.resolveEntityId(id("snowman")));
    }
}
