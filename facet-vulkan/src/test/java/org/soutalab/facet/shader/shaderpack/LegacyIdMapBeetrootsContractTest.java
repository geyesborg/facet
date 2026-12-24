package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The default numeric map used when a pack ships no block.properties
 * folds the field crops onto the wheat id 59 (carrots and potatoes
 * had their own legacy ids, 141/142). Beetroots, the fourth field
 * crop, was missing from that row, so it reported no id at all while
 * wheat, carrots and potatoes reported 59. The block name is
 * {@code beetroots} in both 1.12.2 and modern versions, and its age
 * is the metadata (0-3).
 */
class LegacyIdMapBeetrootsContractTest {

    private static BlockRenderingSettings settings(Path tempDir) throws IOException {
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void beetrootsReports59LikeTheOtherFieldCrops(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        assertEquals(59, settings.resolveBlockId(id("beetroots"), 0));
        assertEquals(59, settings.resolveBlockId(id("beetroots"), 3));
        assertEquals(59, settings.resolveBlockId(id("wheat"), 7));
        assertEquals(59, settings.resolveBlockId(id("carrots"), 7));
        assertEquals(59, settings.resolveBlockId(id("potatoes"), 7));
    }

    @Test
    void neighbouringPlantsAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        // Stems and nether wart are not field crops in this table.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("melon_stem"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("pumpkin_stem"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("nether_wart"), 3));
        // Short and tall plants keep their own ids.
        assertEquals(31, settings.resolveBlockId(id("tallgrass"), 1));
        assertEquals(175, settings.resolveBlockId(id("double_plant"), 3));
    }
}
