package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.error.RusticError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #429 section 8-5: the pack loader's total-work budget. A load under every budget passes
 * unchanged; a load over any budget is refused through the graph's failures (the caller's
 * normal load-failure channel) with a message naming the budget and its limit, never by
 * silently truncating the pack and never as an Error.
 */
class IncludeGraphLoadBudgetContractTest {

    @TempDir
    Path root;

    private void write(String packPath, String content) throws IOException {
        Path file = root.resolve(packPath.substring(1));
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static AbsolutePackPath packPath(String path) {
        return AbsolutePackPath.fromAbsolutePath(path);
    }

    private static IncludeGraph.LoadBudget budget(int files, long lines, long chars, long includes) {
        return new IncludeGraph.LoadBudget(files, lines, chars, includes);
    }

    private static RusticError onlyFailure(IncludeGraph graph) {
        assertEquals(1, graph.getFailures().size(), "expected exactly one recorded failure");
        return graph.getFailures().values().iterator().next();
    }

    @Test
    void underBudgetLoadPassesUnchanged() throws IOException {
        write("/shaders/a.vsh", "#include \"b.glsl\"\nvoid main() {}");
        write("/shaders/b.glsl", "#include \"c.glsl\"\nvec4 helper() { return vec4(1.0); }");
        write("/shaders/c.glsl", "const float k = 1.0;");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")));

        assertTrue(graph.getFailures().isEmpty());
        assertEquals(3, graph.getNodes().size());
        assertEquals(ImmutableList.of("#include \"b.glsl\"", "void main() {}"),
                graph.getNodes().get(packPath("/shaders/a.vsh")).getLines());
        assertEquals(ImmutableList.of("const float k = 1.0;"),
                graph.getNodes().get(packPath("/shaders/c.glsl")).getLines());
    }

    @Test
    void fileCountBudgetRefuses() throws IOException {
        write("/shaders/a.vsh", "#include \"b.glsl\"\n#include \"c.glsl\"");
        write("/shaders/b.glsl", "vec4 b;");
        write("/shaders/c.glsl", "vec4 c;");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(2, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("shader pack load budget exceeded"), error.getMessage());
        assertTrue(error.getMessage().contains("file count"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 2"), error.getMessage());
        assertEquals("error", error.getSeverity());
    }

    @Test
    void totalLinesBudgetRefuses() throws IOException {
        write("/shaders/a.vsh", "1\n2\n3\n4\n5\n6\n7\n8\n9\n10");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, 5, Long.MAX_VALUE, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total lines"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 5"), error.getMessage());
    }

    @Test
    void totalCharsBudgetRefuses() throws IOException {
        write("/shaders/a.vsh", "x".repeat(100));

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, Long.MAX_VALUE, 10, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total characters"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 10"), error.getMessage());
    }

    @Test
    void includeResolutionBudgetRefuses() throws IOException {
        write("/shaders/a.vsh", "#include \"b.glsl\"\n#include \"c.glsl\"");
        write("/shaders/b.glsl", "vec4 b;");
        write("/shaders/c.glsl", "vec4 c;");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 1));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("#include resolutions"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 1"), error.getMessage());
    }

    @Test
    void defaultBudgetValuesAreTheNamedConstants() {
        IncludeGraph.LoadBudget defaults = IncludeGraph.LoadBudget.DEFAULT;

        assertEquals(8192, defaults.maxFiles);
        assertEquals(4_000_000L, defaults.maxTotalLines);
        assertEquals(268_435_456L, defaults.maxTotalChars);
        assertEquals(1_000_000L, defaults.maxIncludeResolutions);
        assertEquals(IncludeGraph.LoadBudget.MAX_FILES, defaults.maxFiles);
        assertEquals(IncludeGraph.LoadBudget.MAX_TOTAL_LINES, defaults.maxTotalLines);
        assertEquals(IncludeGraph.LoadBudget.MAX_TOTAL_CHARS, defaults.maxTotalChars);
        assertEquals(IncludeGraph.LoadBudget.MAX_INCLUDE_RESOLUTIONS, defaults.maxIncludeResolutions);
    }

    @Test
    void breachStopsTheWalkInsteadOfLoadingTheRest() throws IOException {
        // The file-count breach happens while resolving a.vsh's includes; b.glsl is never
        // read into the graph even though it exists, because loading stops at the breach.
        write("/shaders/a.vsh", "#include \"b.glsl\"\n#include \"c.glsl\"");
        write("/shaders/b.glsl", "vec4 b;");
        write("/shaders/c.glsl", "vec4 c;");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(1, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));

        onlyFailure(graph);
        assertTrue(graph.getNodes().isEmpty(), "no file may be loaded past the breach");
        for (Map.Entry<AbsolutePackPath, RusticError> entry : graph.getFailures().entrySet()) {
            assertEquals(packPath("/shaders/a.vsh"), entry.getKey());
        }
    }
}
