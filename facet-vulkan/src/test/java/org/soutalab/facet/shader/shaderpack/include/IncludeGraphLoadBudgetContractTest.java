package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.error.RusticError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    @Test
    void singleFileFarOverCharBudgetIsRefusedWhileReading() throws IOException {
        // The expanded source is far past the budget; the refusal must come from the streaming
        // reader counting against the budget, not from materialising the file and accounting after.
        write("/shaders/a.vsh", "x".repeat(1_000_000));

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, Long.MAX_VALUE, 10, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total characters"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 10"), error.getMessage());
        assertTrue(graph.getNodes().isEmpty());
    }

    @Test
    void manyFilesOverCharBudgetInAggregateAreRefused() throws IOException {
        // No single file is over the budget; together they are, and they are read in parallel, so
        // the shared streaming total has to refuse the load rather than each file passing alone.
        List<AbsolutePackPath> starts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            write("/shaders/p" + i + ".vsh", "x".repeat(100));
            starts.add(packPath("/shaders/p" + i + ".vsh"));
        }

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.copyOf(starts),
                budget(Integer.MAX_VALUE, Long.MAX_VALUE, 150, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total characters"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 150"), error.getMessage());
    }

    @Test
    void fileOfNothingButLineBreaksIsRefusedByLineBudget() throws IOException {
        // Trailing empty lines would be discarded by the split, so the confirmed-line count never
        // rises; the breaks themselves must trip the line budget instead of being read to the end.
        write("/shaders/a.vsh", "\n".repeat(100_000));

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(10, 5, Long.MAX_VALUE, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total lines"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 5"), error.getMessage());
    }

    @Test
    void manyShortLinesAreRefusedByLineBudgetWhileReading() throws IOException {
        write("/shaders/a.vsh", "x\n".repeat(10_000));

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, 5, Long.MAX_VALUE, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total lines"), error.getMessage());
        assertTrue(error.getMessage().contains("limit is 5"), error.getMessage());
    }

    @Test
    void includedFileOverCharBudgetIsRefusedAtTheInclude() throws IOException {
        write("/shaders/a.vsh", "#include \"b.glsl\"\nvoid main() {}");
        write("/shaders/b.glsl", "x".repeat(100_000));

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(Integer.MAX_VALUE, Long.MAX_VALUE, 100, Long.MAX_VALUE));

        RusticError error = onlyFailure(graph);
        assertTrue(error.getMessage().contains("total characters"), error.getMessage());
        assertEquals("/shaders/a.vsh", error.getFile());
        assertEquals(1, error.getLineNumber());
    }

    @Test
    void streamingReadPreservesSplitSemantics() throws IOException {
        write("/shaders/a.vsh",
                "#include \"b.glsl\"\r\n#include \"c.glsl\"\r#include \"d.glsl\"\nvoid main() {}\n\n\n");
        write("/shaders/b.glsl", "\n\nvec4 b;\n");
        write("/shaders/c.glsl", "");
        write("/shaders/d.glsl", "\uFEFFvec4 d;");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")));

        assertTrue(graph.getFailures().isEmpty());
        assertEquals(ImmutableList.of("#include \"b.glsl\"", "#include \"c.glsl\"",
                        "#include \"d.glsl\"", "void main() {}"),
                graph.getNodes().get(packPath("/shaders/a.vsh")).getLines());
        assertEquals(ImmutableList.of("", "", "vec4 b;"),
                graph.getNodes().get(packPath("/shaders/b.glsl")).getLines());
        assertEquals(ImmutableList.of(""),
                graph.getNodes().get(packPath("/shaders/c.glsl")).getLines());
        assertEquals(ImmutableList.of("vec4 d;"),
                graph.getNodes().get(packPath("/shaders/d.glsl")).getLines());
    }

    @Test
    void loadExactlyAtCharAndLineBudgetsPasses() throws IOException {
        // Ten characters on two lines, the second ending in a newline: at both budgets, not over.
        write("/shaders/a.vsh", "12345\n12345\n");

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.vsh")),
                budget(1, 2, 10, Long.MAX_VALUE));

        assertTrue(graph.getFailures().isEmpty());
        assertEquals(ImmutableList.of("12345", "12345"),
                graph.getNodes().get(packPath("/shaders/a.vsh")).getLines());
    }

    @Test
    void manyStartingFilesUnderBudgetAllLoad() throws IOException {
        List<AbsolutePackPath> starts = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            write("/shaders/p" + i + ".vsh", "void main() { /* " + i + " */ }");
            starts.add(packPath("/shaders/p" + i + ".vsh"));
        }

        IncludeGraph graph = new IncludeGraph(root, ImmutableList.copyOf(starts));

        assertTrue(graph.getFailures().isEmpty());
        assertEquals(50, graph.getNodes().size());
    }
}
