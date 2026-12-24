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
 * {@code quartz_pillar} had axis state rows in {@code FlatteningMap}
 * (quartz_block metas 2-4) but no name-level row, so a pack naming it
 * plainly registered the modern name by identity and the runtime
 * {@code quartz_block} reported no material id; only an axis predicate
 * entry resolved. Every other state-only name in the table kept its
 * 1.12.2 name, so identity worked for them.
 */
class FlatteningQuartzPillarContractTest {

    private static BlockRenderingSettings settings(Path tempDir, String blockProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), blockProperties,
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
    void plainQuartzPillarResolvesToPillarMetas(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10040=minecraft:quartz_pillar\n"
                        + "block.10041=minecraft:quartz_block\n");

        // The three axis metas are the pillar; meta 0 stays the plain
        // block and meta 1 the chiseled variant, neither claimed here.
        assertEquals(10040, settings.resolveBlockId(id("quartz_block"), 2));
        assertEquals(10040, settings.resolveBlockId(id("quartz_block"), 3));
        assertEquals(10040, settings.resolveBlockId(id("quartz_block"), 4));
        assertEquals(10041, settings.resolveBlockId(id("quartz_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("quartz_block"), 1));
    }

    @Test
    void quartzPillarAxisPredicateStillNarrows(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10042=minecraft:quartz_pillar:axis=y\n");

        assertEquals(10042, settings.resolveBlockId(id("quartz_block"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("quartz_block"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("quartz_block"), 4));
    }
}
