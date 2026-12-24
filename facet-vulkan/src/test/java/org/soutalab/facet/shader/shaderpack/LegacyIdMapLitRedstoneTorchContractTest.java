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
 * The default numeric map used when a pack ships no block.properties binds
 * the other emissive legacy ids (torch 50, glowstone 89, fire 51, lit
 * redstone lamp 124) but left the lit redstone torch (76) unmapped, so a
 * pack testing {@code mc_Entity == 76} never saw it. The plain modern name
 * {@code redstone_torch} flattens to both runtime halves, so the entry is
 * narrowed by {@code lit=true}: the unlit torch (75) stays unmapped.
 */
class LegacyIdMapLitRedstoneTorchContractTest {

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
    void litRedstoneTorchReports76AndUnlitReportsNone(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of());

        // Floor (meta 5) and wall (metas 1-4) lit torches share the
        // runtime name, so every meta reports the emissive id.
        for (int meta = 1; meta <= 5; meta++) {
            assertEquals(76, settings.resolveBlockId(id("redstone_torch"), meta));
            assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                    settings.resolveBlockId(id("unlit_redstone_torch"), meta));
        }
    }

    @Test
    void neighbouringLegacyIdsAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of());

        assertEquals(50, settings.resolveBlockId(id("torch"), 0));
        assertEquals(89, settings.resolveBlockId(id("glowstone"), 0));
        assertEquals(51, settings.resolveBlockId(id("fire"), 0));
        assertEquals(124, settings.resolveBlockId(id("lit_redstone_lamp"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("redstone_lamp"), 0));
    }
}
