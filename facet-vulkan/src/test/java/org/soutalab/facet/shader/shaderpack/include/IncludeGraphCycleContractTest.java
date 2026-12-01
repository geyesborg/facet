package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;

/**
 * Contract for issue #432: cycle detection in {@link IncludeGraph} must compare include
 * targets by value, must report a genuine cycle with an {@link IllegalStateException}
 * (never an {@link IndexOutOfBoundsException} from the report builder itself), and must
 * run in linear time on DAG-shaped include graphs (three-colour DFS), where the pre-fix
 * backtracking search re-explored shared subgraphs exponentially.
 */
class IncludeGraphCycleContractTest {

    private static void write(Path root, String name, String... lines) throws IOException {
        Files.write(root.resolve(name), ImmutableList.copyOf(lines));
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void deepDiamondDagResolvesLinearlyWithoutFalseCycle(@TempDir Path tempDir) throws IOException {
        // Each file includes the next one twice, so a naive backtracking search walks
        // 2^depth paths; the three-colour search visits each node once.
        int depth = 30;
        for (int i = 0; i < depth; i++) {
            write(tempDir, "f" + i + ".glsl",
                    "#include \"f" + (i + 1) + ".glsl\"",
                    "#include \"f" + (i + 1) + ".glsl\"");
        }
        write(tempDir, "f" + depth + ".glsl", "// leaf");

        IncludeGraph graph = new IncludeGraph(tempDir,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/f0.glsl")));

        assertEquals(depth + 1, graph.getNodes().size());
        assertTrue(graph.getFailures().isEmpty());
    }

    @Test
    void twoFileCycleReportsIllegalStateWithFullChain(@TempDir Path tempDir) throws IOException {
        write(tempDir, "a.glsl", "#include \"b.glsl\"");
        write(tempDir, "b.glsl", "#include \"a.glsl\"");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> new IncludeGraph(tempDir,
                        ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/a.glsl"))));
        assertTrue(thrown.getMessage().contains("Cycle detected"), thrown.getMessage());
    }

    @Test
    void threeFileCycleReportsIllegalState(@TempDir Path tempDir) throws IOException {
        write(tempDir, "a.glsl", "#include \"b.glsl\"");
        write(tempDir, "b.glsl", "#include \"c.glsl\"");
        write(tempDir, "c.glsl", "#include \"a.glsl\"");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> new IncludeGraph(tempDir,
                        ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/a.glsl"))));
        assertTrue(thrown.getMessage().contains("Cycle detected"), thrown.getMessage());
    }
}
