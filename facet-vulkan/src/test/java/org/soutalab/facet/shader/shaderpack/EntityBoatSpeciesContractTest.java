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
 * The modern species boats/raft are the one 1.12.2 {@code boat} entity
 * (species is its {@code Type} NBT, not a registry name), so a pack
 * naming {@code oak_boat} and friends in entity.properties mapped
 * nothing while the runtime lookup only ever asks for {@code boat}.
 * They collapse onto it the way splash/lingering potion collapse onto
 * {@code potion}; an explicit {@code boat} entry still wins.
 */
class EntityBoatSpeciesContractTest {

    private static BlockRenderingSettings settings(Path dir, String entityProperties)
            throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("entity.properties"), entityProperties,
                StandardCharsets.UTF_8);
        IdMap idMap = new IdMap(dir,
                new ShaderPackOptions(new IncludeGraph(dir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void eachSpeciesBoatResolvesToTheLegacyBoat(@TempDir Path tempDir) throws IOException {
        List<String> species = List.of("oak_boat", "spruce_boat", "birch_boat",
                "jungle_boat", "acacia_boat", "dark_oak_boat",
                "mangrove_boat", "cherry_boat", "pale_oak_boat", "bamboo_raft");
        for (String name : species) {
            BlockRenderingSettings settings = settings(tempDir.resolve(name),
                    "entity.10=minecraft:" + name + "\nentity.14=minecraft:zombie\n");
            assertEquals(10, settings.resolveEntityId(id("boat")), name);
            assertEquals(14, settings.resolveEntityId(id("zombie")), name);
        }
    }

    @Test
    void chestBoatStaysUnmapped(@TempDir Path tempDir) throws IOException {
        // Distinct modern entity, no 1.12.2 counterpart: collapsing
        // it onto "boat" is a maintainer call, so for now a pack
        // naming only oak_chest_boat must not claim the boat id.
        BlockRenderingSettings settings = settings(tempDir,
                "entity.10=minecraft:oak_chest_boat\nentity.14=minecraft:zombie\n");
        assertEquals(-1, settings.resolveEntityId(id("boat")));
        assertEquals(14, settings.resolveEntityId(id("zombie")));
    }

    @Test
    void explicitBoatEntryStillWinsOverTheSpeciesAlias(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:oak_boat
                entity.20=minecraft:boat
                """);

        assertEquals(20, settings.resolveEntityId(id("boat")));
    }
}
