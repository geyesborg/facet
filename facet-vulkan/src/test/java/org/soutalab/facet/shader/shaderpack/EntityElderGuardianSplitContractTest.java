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
 * The elder guardian split off in 1.13: in 1.12.2 it is the one
 * {@code guardian} entity carrying {@code Elder=1}, so a pack naming
 * the modern {@code elder_guardian} in entity.properties mapped
 * nothing while the runtime lookup only ever asks for
 * {@code guardian}. It is the same NBT split shape as
 * skeleton/wither_skeleton; a plain {@code guardian} entry still
 * wins for {@code Elder=0}.
 */
class EntityElderGuardianSplitContractTest {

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

    private static BlockRenderingSettings.NbtAccess elder(String value) {
        return Map.of("Elder", value)::get;
    }

    @Test
    void elderGuardianResolvesOnlyForElderGuardians(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:elder_guardian
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("guardian"), elder("1")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("guardian"), elder("0")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("guardian")));
        assertEquals(14, settings.resolveEntityId(id("zombie"), elder("1")));
    }

    @Test
    void plainGuardianEntryStillWinsForNonElderGuardians(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:elder_guardian
                entity.20=minecraft:guardian
                """);

        assertEquals(10, settings.resolveEntityId(id("guardian"), elder("1")));
        assertEquals(20, settings.resolveEntityId(id("guardian"), elder("0")));
    }
}
