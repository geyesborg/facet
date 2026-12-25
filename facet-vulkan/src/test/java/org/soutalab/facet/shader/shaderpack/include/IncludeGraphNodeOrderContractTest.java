package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;

/**
 * {@code getNodes()} / {@code getFailures()} iteration order is
 * observable: {@code ShaderPackOptions} merges each file's option set
 * in {@code getNodes()} order and {@code ShaderPack} reports load
 * failures in {@code getFailures()} order. Both tables were plain
 * {@code HashMap}s copied into {@code ImmutableMap}s, so that order
 * was hash-bucket order of the pack paths - arbitrary, and shifting
 * with table size. Both now iterate in discovery order: seeded
 * starting paths in the order given, then included files in the
 * order the walk first discovered them.
 */
class IncludeGraphNodeOrderContractTest {

    private static List<String> nodePaths(IncludeGraph graph) {
        List<String> paths = new ArrayList<>();
        graph.getNodes().keySet().forEach(path -> paths.add(path.getPathString()));
        return paths;
    }

    private static List<String> failurePaths(IncludeGraph graph) {
        List<String> paths = new ArrayList<>();
        graph.getFailures().keySet().forEach(path -> paths.add(path.getPathString()));
        return paths;
    }

    @Test
    void nodesIterateInDiscoveryOrder(@TempDir Path tempDir) throws IOException {
        List<String> starts = List.of(
                "alpha", "bravo", "charlie", "delta", "echo", "foxtrot");
        for (String start : starts) {
            String body = start.equals("alpha")
                    ? "#include \"leaf-one.glsl\"\n#include \"leaf-two.glsl\"\n"
                    : "// leaf\n";
            Files.writeString(tempDir.resolve(start + ".glsl"), body);
        }
        Files.writeString(tempDir.resolve("leaf-one.glsl"), "// one\n");
        Files.writeString(tempDir.resolve("leaf-two.glsl"), "// two\n");

        ImmutableList.Builder<AbsolutePackPath> startingPaths = ImmutableList.builder();
        starts.forEach(start -> startingPaths.add(
                AbsolutePackPath.fromAbsolutePath("/" + start + ".glsl")));
        IncludeGraph graph = new IncludeGraph(tempDir, startingPaths.build());

        assertTrue(graph.getFailures().isEmpty());
        assertEquals(List.of(
                "/alpha.glsl", "/bravo.glsl", "/charlie.glsl", "/delta.glsl",
                "/echo.glsl", "/foxtrot.glsl", "/leaf-one.glsl", "/leaf-two.glsl"),
                nodePaths(graph),
                "seeded paths in seed order, then includes in discovery order");

        IncludeGraph mapped = graph.map(path -> (index, line) -> line);
        assertEquals(nodePaths(graph), nodePaths(mapped),
                "map() keeps the same node order");
    }

    @Test
    void failuresIterateInDiscoveryOrder(@TempDir Path tempDir) throws IOException {
        StringBuilder root = new StringBuilder();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            root.append("#include \"missing").append(i).append(".glsl\"\n");
            expected.add("/missing" + i + ".glsl");
        }
        Files.writeString(tempDir.resolve("root.glsl"), root.toString());

        IncludeGraph graph = new IncludeGraph(tempDir,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/root.glsl")));

        assertEquals(List.of("/root.glsl"), nodePaths(graph));
        assertEquals(expected, failurePaths(graph),
                "missing includes reported in include line order, not hash order");
    }
}
