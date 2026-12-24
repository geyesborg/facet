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
 * {@code dirt_path}/{@code nether_quartz_ore}/{@code snow_block}/
 * {@code powered_rail} had no item counterpart, and
 * {@code slime_block} (plain {@code slime}
 * in 1.12.2) had neither side. The map pair swaps which name is unmarked,
 * like the existing melon pair. The gold tools and armour were
 * {@code gold_*} in 1.12.2 and became {@code golden_*} with the
 * flattening, and likewise had no rows.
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
                        + "item.10033=minecraft:snow_block\n"
                        + "item.10041=minecraft:slime_block\n"
                        + "item.10042=minecraft:powered_rail\n");

        assertEquals(10031, itemId(idMap, "grass_path"));
        assertEquals(10032, itemId(idMap, "quartz_ore"));
        assertEquals(10033, itemId(idMap, "snow"));
        // The layer keeps its own legacy name; naming the block must
        // not claim it.
        assertEquals(-1, itemId(idMap, "snow_layer"));
        assertEquals(10041, itemId(idMap, "slime"));
        // The ball keeps its own name; naming the block must not
        // claim it.
        assertEquals(-1, itemId(idMap, "slime_ball"));
        // 1.12.2 registered the powered rail as golden_rail, block
        // and item; the other rails kept their names, so naming
        // powered_rail must not claim them.
        assertEquals(10042, itemId(idMap, "golden_rail"));
        assertEquals(-1, itemId(idMap, "detector_rail"));
        assertEquals(-1, itemId(idMap, "activator_rail"));
        assertEquals(-1, itemId(idMap, "rail"));
    }

    @Test
    void goldenToolsAndArmourResolveToGoldNames(@TempDir Path tempDir) throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10036=minecraft:golden_sword minecraft:golden_shovel "
                        + "minecraft:golden_pickaxe minecraft:golden_axe "
                        + "minecraft:golden_hoe\n"
                        + "item.10037=minecraft:golden_helmet "
                        + "minecraft:golden_chestplate minecraft:golden_leggings "
                        + "minecraft:golden_boots\n"
                        + "item.10038=minecraft:golden_horse_armor "
                        + "minecraft:gold_ingot\n");

        assertEquals(10036, itemId(idMap, "gold_sword"));
        assertEquals(10036, itemId(idMap, "gold_shovel"));
        assertEquals(10036, itemId(idMap, "gold_pickaxe"));
        assertEquals(10036, itemId(idMap, "gold_axe"));
        assertEquals(10036, itemId(idMap, "gold_hoe"));
        assertEquals(10037, itemId(idMap, "gold_helmet"));
        assertEquals(10037, itemId(idMap, "gold_chestplate"));
        assertEquals(10037, itemId(idMap, "gold_leggings"));
        assertEquals(10037, itemId(idMap, "gold_boots"));
        // Already golden / still gold in 1.12.2: identity only, the
        // golden_ prefix must not invent gold_horse_armor.
        assertEquals(10038, itemId(idMap, "golden_horse_armor"));
        assertEquals(10038, itemId(idMap, "gold_ingot"));
        assertEquals(-1, itemId(idMap, "gold_horse_armor"));
    }

    @Test
    void explicitLegacyGoldEntryWinsOverGoldenRename(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10039=minecraft:golden_sword\n"
                        + "item.10040=minecraft:gold_sword\n");

        assertEquals(10040, itemId(idMap, "gold_sword"));
    }

    @Test
    void mapPairSwapsWhichNameIsUnmarked(@TempDir Path tempDir) throws IOException {
        IdMap filled = idMap(tempDir, "item.10034=minecraft:filled_map\n");
        assertEquals(10034, itemId(filled, "map"));

        IdMap empty = idMap(tempDir, "item.10035=minecraft:map\n");
        assertEquals(10035, itemId(empty, "empty_map"));
    }
}
