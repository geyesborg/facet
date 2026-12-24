package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
 * {@code ItemFlatteningMap} had no rows for several plain modern item
 * renames, so a pack naming them in {@code item.properties} registered
 * them by identity and the held 1.12.2 items reported no material id:
 * {@code oak_boat} was {@code boat}, {@code writable_book} was
 * {@code book_and_quill}, {@code dragon_breath} was
 * {@code dragons_breath}, and the block-side renames
 * {@code dirt_path}/{@code nether_quartz_ore}/{@code snow_block} had
 * no item counterpart. The map pair swaps which name is unmarked,
 * like the existing melon pair.
 */
class ItemFlatteningPlainRenameContractTest {

    private static IdMap idMap(Path tempDir, String itemProperties) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), itemProperties,
                StandardCharsets.UTF_8);
        return new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static int itemId(IdMap idMap, String name) {
        return idMap.getItemIdMap().getInt(new NamespacedId("minecraft", name));
    }

    @Test
    void plainRenamesResolveToLegacyNames(@TempDir Path tempDir) throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10030=minecraft:oak_boat minecraft:writable_book "
                        + "minecraft:dragon_breath\n");

        assertEquals(10030, itemId(idMap, "boat"));
        assertEquals(10030, itemId(idMap, "book_and_quill"));
        assertEquals(10030, itemId(idMap, "dragons_breath"));
        // Species boats already carry their modern names; naming the
        // oak boat must not claim them.
        assertEquals(-1, itemId(idMap, "spruce_boat"));
        assertEquals(-1, itemId(idMap, "written_book"));
    }

    @Test
    void blockSideRenamesResolveForHeldItems(@TempDir Path tempDir) throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10031=minecraft:dirt_path\n"
                        + "item.10032=minecraft:nether_quartz_ore\n"
                        + "item.10033=minecraft:snow_block\n");

        assertEquals(10031, itemId(idMap, "grass_path"));
        assertEquals(10032, itemId(idMap, "quartz_ore"));
        assertEquals(10033, itemId(idMap, "snow"));
        // The layer keeps its own legacy name; naming the block must
        // not claim it.
        assertEquals(-1, itemId(idMap, "snow_layer"));
    }

    @Test
    void mapPairSwapsWhichNameIsUnmarked(@TempDir Path tempDir) throws IOException {
        IdMap filled = idMap(tempDir, "item.10034=minecraft:filled_map\n");
        assertEquals(10034, itemId(filled, "map"));

        IdMap empty = idMap(tempDir, "item.10035=minecraft:map\n");
        assertEquals(10035, itemId(empty, "empty_map"));
    }
}
