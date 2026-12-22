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
 * Modern illager names resolve through entity.properties: evoker, vindicator,
 * illusioner and evoker_fangs are the post-1.12 spellings of the runtime
 * evocation_illager, vindication_illager, illusion_illager and
 * evocation_fangs, and were missing from the flattening table, so those
 * entries were dead. An explicit legacy-name entry still wins.
 */
class EntityIllagerRenameContractTest {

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
    void modernIllagerNamesResolveToTheirRuntimeEntities(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:evoker
                entity.11=minecraft:vindicator
                entity.12=minecraft:illusioner
                entity.13=minecraft:evoker_fangs
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("evocation_illager")));
        assertEquals(11, settings.resolveEntityId(id("vindication_illager")));
        assertEquals(12, settings.resolveEntityId(id("illusion_illager")));
        assertEquals(13, settings.resolveEntityId(id("evocation_fangs")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitLegacyNameWinsOverTheModernAlias(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:evoker
                entity.20=minecraft:evocation_illager
                """);

        assertEquals(20, settings.resolveEntityId(id("evocation_illager")));
    }
}
