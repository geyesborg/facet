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
 * binds every stained glass colour to 95 and every stained pane to
 * 160, but plain glass and glass pane - the unstained members of the
 * same two families, legacy ids 20 and 102 - had no row, so they
 * reported no id at all while their stained variants reported
 * 95/160. Both names are {@code glass}/{@code glass_pane} in 1.12.2
 * and modern versions, so they resolve by identity.
 */
class LegacyIdMapPlainGlassContractTest {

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
    void plainGlassAndPaneReportTheirLegacyIds(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        assertEquals(20, settings.resolveBlockId(id("glass"), 0));
        assertEquals(102, settings.resolveBlockId(id("glass_pane"), 0));
    }

    @Test
    void stainedAndNeighbouringBlocksAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        // Stained family members keep their ids (runtime names with
        // colour metas: white is meta 0, black is meta 15).
        assertEquals(95, settings.resolveBlockId(id("stained_glass"), 0));
        assertEquals(95, settings.resolveBlockId(id("stained_glass"), 15));
        assertEquals(160, settings.resolveBlockId(id("stained_glass_pane"), 0));
        assertEquals(160, settings.resolveBlockId(id("stained_glass_pane"), 15));
        // Neighbouring legacy ids keep their own blocks.
        assertEquals(79, settings.resolveBlockId(id("ice"), 0));
        assertEquals(18, settings.resolveBlockId(id("leaves"), 0));
        assertEquals(4, settings.resolveBlockId(id("cobblestone"), 0));
    }
}
