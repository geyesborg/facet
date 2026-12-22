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
 * A plain modern entry for a block that is two runtime blocks in 1.12.2
 * (repeater/comparator/furnace/redstone torch/ore/lamp/daylight detector)
 * covers both halves. Only the unlit/unpowered half was registered, so
 * the lit or powered block - the emissive one a pack is usually naming -
 * reported no material id. State-narrowed entries still narrow.
 */
class FlatteningSplitBlockContractTest {

    private static BlockRenderingSettings settings(Path tempDir, Map<String, String> files)
            throws IOException {
        for (var file : files.entrySet()) {
            Files.writeString(tempDir.resolve(file.getKey()), file.getValue(),
                    StandardCharsets.UTF_8);
        }
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void plainEntriesCoverBothHalves(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("block.properties", """
                block.100=minecraft:repeater
                block.101=minecraft:comparator
                block.102=minecraft:furnace
                block.103=minecraft:redstone_torch
                block.104=minecraft:redstone_ore
                block.105=minecraft:redstone_lamp
                block.106=minecraft:daylight_detector
                block.107=minecraft:redstone_wall_torch
                """));

        assertEquals(100, settings.resolveBlockId(id("unpowered_repeater"), 0));
        assertEquals(100, settings.resolveBlockId(id("powered_repeater"), 0));
        assertEquals(101, settings.resolveBlockId(id("unpowered_comparator"), 0));
        assertEquals(101, settings.resolveBlockId(id("powered_comparator"), 0));
        assertEquals(102, settings.resolveBlockId(id("furnace"), 0));
        assertEquals(102, settings.resolveBlockId(id("lit_furnace"), 0));
        assertEquals(103, settings.resolveBlockId(id("redstone_torch"), 0));
        assertEquals(103, settings.resolveBlockId(id("unlit_redstone_torch"), 0));
        assertEquals(104, settings.resolveBlockId(id("redstone_ore"), 0));
        assertEquals(104, settings.resolveBlockId(id("lit_redstone_ore"), 0));
        assertEquals(105, settings.resolveBlockId(id("redstone_lamp"), 0));
        assertEquals(105, settings.resolveBlockId(id("lit_redstone_lamp"), 0));
        assertEquals(106, settings.resolveBlockId(id("daylight_detector"), 0));
        assertEquals(106, settings.resolveBlockId(id("daylight_detector_inverted"), 0));
        assertEquals(107, settings.resolveBlockId(id("redstone_torch"), 1));
        assertEquals(107, settings.resolveBlockId(id("unlit_redstone_torch"), 1));
    }

    @Test
    void stateNarrowedEntriesStillNarrow(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("block.properties", """
                block.100=minecraft:furnace:lit=true
                block.101=minecraft:repeater:powered=true
                """));

        assertEquals(100, settings.resolveBlockId(id("lit_furnace"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("furnace"), 0));
        assertEquals(101, settings.resolveBlockId(id("powered_repeater"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("unpowered_repeater"), 0));
    }
}
