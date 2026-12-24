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
 * {@code FlatteningMap} had no rows for several modern decorative
 * block names whose 1.12.2 form differs: {@code magma_block} was
 * {@code magma}, {@code slime_block} was {@code slime},
 * {@code red_nether_bricks} was {@code red_nether_brick},
 * {@code end_stone_bricks} was {@code end_bricks}, the prismarine and
 * chiseled-quartz variants are metadata splits, and every concrete /
 * concrete-powder colour is a metadata variant. A pack naming the
 * modern forms registered them by identity, so the runtime blocks
 * reported no material id.
 */
class FlatteningDecorativeBlockContractTest {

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
    void modernRenamesResolveToLegacyNames(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10020=minecraft:magma_block minecraft:red_nether_bricks "
                        + "minecraft:end_stone_bricks minecraft:slime_block\n");

        assertEquals(10020, settings.resolveBlockId(id("magma"), 0));
        assertEquals(10020, settings.resolveBlockId(id("red_nether_brick"), 0));
        assertEquals(10020, settings.resolveBlockId(id("end_bricks"), 0));
        assertEquals(10020, settings.resolveBlockId(id("slime"), 0));
        // The ball is a different item; naming the block must not
        // claim it on the block side either.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("slime_ball"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("stone"), 0));
    }

    @Test
    void prismarineAndQuartzVariantsResolveToTheirMetas(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10021=minecraft:prismarine\n"
                        + "block.10022=minecraft:prismarine_bricks\n"
                        + "block.10023=minecraft:dark_prismarine\n"
                        + "block.10024=minecraft:quartz_block\n"
                        + "block.10025=minecraft:chiseled_quartz_block\n");

        assertEquals(10021, settings.resolveBlockId(id("prismarine"), 0));
        assertEquals(10022, settings.resolveBlockId(id("prismarine"), 1));
        assertEquals(10023, settings.resolveBlockId(id("prismarine"), 2));
        assertEquals(10024, settings.resolveBlockId(id("quartz_block"), 0));
        assertEquals(10025, settings.resolveBlockId(id("quartz_block"), 1));
        // Pillar metas belong to quartz_pillar, which was not named.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("quartz_block"), 2));
    }

    @Test
    void concreteColoursResolveToTheirMetas(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10026=minecraft:white_concrete\n"
                        + "block.10027=minecraft:black_concrete\n"
                        + "block.10028=minecraft:red_concrete_powder\n");

        assertEquals(10026, settings.resolveBlockId(id("concrete"), 0));
        assertEquals(10027, settings.resolveBlockId(id("concrete"), 15));
        assertEquals(10028, settings.resolveBlockId(id("concrete_powder"), 14));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("concrete"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("concrete_powder"), 0));
    }
}
