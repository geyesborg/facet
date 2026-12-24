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
 * The modern {@code tnt} entity name resolves through
 * entity.properties: it is the post-1.12 spelling of the runtime
 * {@code primed_tnt} (the name {@code EntityList.getKey} returns in
 * 1.12.2), but the flattening row pointed at {@code PrimedTnt},
 * which {@code NamespacedId} lowercases to {@code primedtnt} - a
 * name no runtime lookup asks for, so a pack naming {@code tnt}
 * mapped nothing. An explicit legacy-name entry still wins, and
 * the distinct {@code tnt_minecart} entity stays separate.
 */
class EntityPrimedTntRenameContractTest {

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
    void modernTntNameResolvesToTheRuntimeEntity(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:tnt
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("primed_tnt")));
        assertEquals(-1, settings.resolveEntityId(id("tnt_minecart")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitLegacyNameWinsOverTheModernAlias(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:tnt
                entity.20=minecraft:primed_tnt
                """);

        assertEquals(20, settings.resolveEntityId(id("primed_tnt")));
    }
}
