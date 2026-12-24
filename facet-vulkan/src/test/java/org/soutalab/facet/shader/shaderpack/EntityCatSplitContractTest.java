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
 * The cat split off the ocelot in 1.14: in 1.12.2 a tamed ocelot is
 * the one {@code ocelot} entity carrying {@code CatType} 1-3, while
 * {@code CatType=0} is the wild ocelot, so a pack naming the modern
 * {@code cat} in entity.properties mapped nothing while the runtime
 * lookup only ever asks for {@code ocelot}. Same NBT split shape as
 * the elder guardian; a plain {@code ocelot} entry still wins for
 * wild ocelots, and a missing {@code CatType} tag does not widen
 * the cat id onto every ocelot.
 */
class EntityCatSplitContractTest {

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

    private static BlockRenderingSettings.NbtAccess catType(String value) {
        return Map.of("CatType", value)::get;
    }

    @Test
    void catResolvesOnlyForTamedOcelots(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:cat
                entity.14=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("ocelot"), catType("1")));
        assertEquals(10, settings.resolveEntityId(id("ocelot"), catType("2")));
        assertEquals(10, settings.resolveEntityId(id("ocelot"), catType("3")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("ocelot"), catType("0")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("ocelot"), name -> null));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("ocelot")));
        assertEquals(14, settings.resolveEntityId(id("zombie"), catType("1")));
    }

    @Test
    void plainOcelotEntryStillWinsForWildOcelots(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:cat
                entity.20=minecraft:ocelot
                """);

        assertEquals(10, settings.resolveEntityId(id("ocelot"), catType("1")));
        assertEquals(20, settings.resolveEntityId(id("ocelot"), catType("0")));
        assertEquals(20, settings.resolveEntityId(id("ocelot"), name -> null));
    }
}
