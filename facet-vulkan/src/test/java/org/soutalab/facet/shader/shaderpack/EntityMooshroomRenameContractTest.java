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
 * The modern {@code mooshroom} name resolves through entity.properties:
 * it is the post-1.12 spelling of the runtime {@code mushroom_cow}
 * (the name {@code EntityList.getKey} returns in 1.12.2), but the
 * flattening row pointed at {@code MushroomCow}, a name no runtime
 * lookup asks for, so a pack naming {@code mooshroom} mapped nothing.
 * An explicit legacy-name entry still wins, and the plain cow the
 * mooshroom extends stays separate.
 */
class EntityMooshroomRenameContractTest {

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
    void modernMooshroomNameResolvesToTheRuntimeEntity(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:mooshroom
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("mushroom_cow")));
        assertEquals(-1, settings.resolveEntityId(id("cow")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitLegacyNameWinsOverTheModernAlias(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:mooshroom
                entity.20=minecraft:mushroom_cow
                """);

        assertEquals(20, settings.resolveEntityId(id("mushroom_cow")));
    }
}
