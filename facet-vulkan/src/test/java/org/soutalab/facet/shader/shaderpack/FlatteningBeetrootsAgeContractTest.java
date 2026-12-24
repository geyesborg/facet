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
 * Beetroots kept its name in 1.12.2 and its metadata is the growth age
 * itself, but unlike wheat, carrots and potatoes (age 0-7) it only grows
 * through age 0-3. The crop age rows covered the other three field crops
 * and both stems, so a predicate entry such as beetroots:age=3 fell back
 * to the identity entry and silently widened to every metadata value
 * instead of narrowing to meta 3.
 */
class FlatteningBeetrootsAgeContractTest {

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
    void matureBeetrootsPredicateNarrowsToMeta3(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.100=minecraft:beetroots:age=3\n");
        assertEquals(100, settings.resolveBlockId(id("beetroots"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("beetroots"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("beetroots"), 2));
        // The other field crops keep their own age rows.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("wheat"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("carrots"), 3));
    }

    @Test
    void youngBeetrootsPredicateNarrowsToMeta0(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.101=minecraft:beetroots:age=0\n");
        assertEquals(101, settings.resolveBlockId(id("beetroots"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("beetroots"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("beetroots"), 3));
    }

    @Test
    void plainBeetrootsStillCoversEveryAge(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.100=minecraft:beetroots\n");
        assertEquals(100, settings.resolveBlockId(id("beetroots"), 0));
        assertEquals(100, settings.resolveBlockId(id("beetroots"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("potatoes"), 3));
    }
}
