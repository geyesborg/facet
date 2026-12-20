package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.include.IncludeProcessor;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.Profile;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;

import com.google.common.collect.ImmutableList;

/**
 * Deep-but-valid include chains (round 23 F22): a profile chain deeper than
 * the old 256-level cap was refused outright, and the #include cycle walk,
 * expansion and hashing recursed once per include level, so a chain inside
 * the loader's file budget could overflow the call stack. All four seats are
 * explicit-stack now; ordering, cycle refusal and the expansion budget are
 * unchanged neighbours.
 */
class DeepIncludeChainContractTest {

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void deepProfileChainResolvesPastTheOldCap() {
        int depth = 5000;
        Map<String, List<String>> tree = new LinkedHashMap<>();
        for (int i = 0; i < depth; i++) {
            tree.put("P" + i, List.of("profile.P" + (i + 1)));
        }
        tree.put("P" + depth, List.of("OPT_A=1", "!program.gbuffers_water"));

        ProfileSet set = ProfileSet.fromTree(tree, OptionSet.builder().build());

        assertEquals(depth + 1, set.size());
        Map<String, Profile> byName = new LinkedHashMap<>();
        set.forEach(byName::put);
        assertEquals("1", byName.get("P0").optionValues.get("OPT_A"));
        assertEquals(List.of("gbuffers_water"), byName.get("P0").disabledPrograms);
    }

    @Test
    void profileIncludeOrderingIsUnchanged() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("BASE", List.of("OPT_A=base", "OPT_B=base"));
        tree.put("OVER", List.of("OPT_A=before", "profile.BASE", "OPT_B=after"));

        ProfileSet set = ProfileSet.fromTree(tree, OptionSet.builder().build());

        Map<String, Profile> byName = new LinkedHashMap<>();
        set.forEach(byName::put);
        // The include overwrites entries before it; entries after it win.
        assertEquals("base", byName.get("OVER").optionValues.get("OPT_A"));
        assertEquals("after", byName.get("OVER").optionValues.get("OPT_B"));
    }

    private static IncludeGraph deepGraph(Path root, int depth, boolean cycle) throws IOException {
        for (int i = 0; i < depth; i++) {
            Files.write(root.resolve("f" + i + ".glsl"),
                    List.of("#include \"f" + (i + 1) + ".glsl\"", "// level " + i));
        }
        Files.write(root.resolve("f" + depth + ".glsl"),
                cycle ? List.of("#include \"f0.glsl\"") : List.of("// leaf"));
        return new IncludeGraph(root,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/f0.glsl")));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void deepIncludeChainExpandsAndHashes(@TempDir Path tempDir) throws IOException {
        int depth = 4000;
        IncludeGraph graph = deepGraph(tempDir, depth, false);
        assertEquals(depth + 1, graph.getNodes().size());
        assertTrue(graph.getFailures().isEmpty());

        IncludeProcessor processor = new IncludeProcessor(graph);
        AbsolutePackPath start = AbsolutePackPath.fromAbsolutePath("/f0.glsl");
        ImmutableList<String> expanded = processor.getIncludedFile(start);
        assertEquals(depth + 1, expanded.size());
        assertEquals("// leaf", expanded.get(0));
        assertEquals("// level 0", expanded.get(depth));

        byte[] hash = processor.getIncludedFileHash(start);
        assertEquals(32, hash.length);
        assertArrayEquals(hash, processor.getIncludedFileHash(start));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void deepIncludeCycleStillRefuses(@TempDir Path tempDir) throws IOException {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> deepGraph(tempDir, 2000, true));
        assertTrue(thrown.getMessage().contains("Cycle detected"), thrown.getMessage());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void expansionBudgetStillRefusesDeepChain(@TempDir Path tempDir) throws IOException {
        IncludeGraph graph = deepGraph(tempDir, 500, false);
        IncludeProcessor processor = new IncludeProcessor(graph).setMaxExpandedLines(100);
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> processor.getIncludedFile(AbsolutePackPath.fromAbsolutePath("/f0.glsl")));
        assertTrue(thrown.getMessage().contains("expansion budget exceeded"), thrown.getMessage());
    }
}
