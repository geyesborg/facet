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
 * Modern item names whose 1.12.2 registry name differs resolve through
 * item.properties, the way modern entity names already resolve through
 * entity.properties: the item map had no flattening augment at all, so
 * a pack naming firework_rocket, oak_door, sugar_cane or a music disc
 * registered those names by identity and the held-item lookup, which
 * asks for the 1.12.2 name, mapped nothing. An explicit legacy-name
 * entry still wins over the alias.
 */
class ItemModernRenameContractTest {

    private static BlockRenderingSettings settings(Path tempDir, String itemProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), itemProperties,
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
    void modernNamesResolveToTheirRuntimeItems(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                item.10=minecraft:firework_rocket
                item.11=minecraft:oak_door
                item.12=minecraft:sugar_cane
                item.13=minecraft:music_disc_cat
                item.14=minecraft:melon_slice
                item.15=minecraft:diamond_sword
                """);

        assertEquals(10, settings.resolveItemId(id("fireworks")));
        assertEquals(11, settings.resolveItemId(id("wooden_door")));
        assertEquals(12, settings.resolveItemId(id("reeds")));
        assertEquals(13, settings.resolveItemId(id("record_cat")));
        assertEquals(14, settings.resolveItemId(id("melon")));
        assertEquals(15, settings.resolveItemId(id("diamond_sword")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveItemId(id("fireworks_charge")));
    }

    @Test
    void explicitLegacyNameWinsOverTheModernAlias(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                item.10=minecraft:firework_rocket
                item.20=minecraft:fireworks
                """);

        assertEquals(20, settings.resolveItemId(id("fireworks")));
    }
}
