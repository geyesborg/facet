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
 * The default numeric map used when a pack ships no block.properties binds
 * id 31 to the short plants. It named grass (tallgrass meta 1) but not
 * fern (tallgrass meta 2, the other 1.12.2 short plant), so fern
 * reported no id while grass reported 31.
 */
class LegacyIdMapFernContractTest {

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
    void fernReports31LikeGrass(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        assertEquals(31, settings.resolveBlockId(id("tallgrass"), 1));
        assertEquals(31, settings.resolveBlockId(id("tallgrass"), 2));
        // Meta 0 is the dead shrub, not a short plant: still unmapped.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("tallgrass"), 0));
    }

    @Test
    void neighbouringLegacyIdsAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        // Large fern is a tall plant (175), not a short one.
        assertEquals(175, settings.resolveBlockId(id("double_plant"), 3));
        assertEquals(59, settings.resolveBlockId(id("wheat"), 0));
        assertEquals(37, settings.resolveBlockId(id("red_flower"), 0));
    }
}
