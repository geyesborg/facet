package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The include-expansion budget bounds characters as well as lines: a diamond of includes over one
 * long line stays inside the line cap (and inside the graph load budget, which charges each file
 * once) while the joined source grows without bound, so expansion must be refused by the named
 * character budget before any join. Repetitions are charged per repetition, not once per file.
 */
class IncludeProcessorExpansionBudgetContractTest {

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

    /** leaf.glsl holding {@code leafLine}; f1 includes it twice, each fN includes f(N-1) twice. */
    private IncludeGraph diamond(String leafLine, int levels) throws IOException {
        write("/shaders/leaf.glsl", leafLine);
        write("/shaders/f1.glsl", "#include \"leaf.glsl\"\n#include \"leaf.glsl\"");
        for (int level = 2; level <= levels; level++) {
            write("/shaders/f" + level + ".glsl",
                    "#include \"f" + (level - 1) + ".glsl\"\n#include \"f" + (level - 1) + ".glsl\"");
        }
        write("/shaders/a.fsh", "#include \"f" + levels + ".glsl\"");
        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.fsh")));
        assertTrue(graph.getFailures().isEmpty(), () -> graph.getFailures().toString());
        return graph;
    }

    @Test
    void diamondOverLongLineRefusedByCharBudget() throws IOException {
        // 64 repetitions of a 1,000-char line: 64 lines, ~64k joined characters.
        IncludeGraph graph = diamond("//" + "x".repeat(998), 6);
        IncludeProcessor processor = new IncludeProcessor(graph).setMaxExpandedChars(10_000);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> processor.getIncludedFile(packPath("/shaders/a.fsh")));
        assertTrue(error.getMessage().contains("expansion budget exceeded"), error.getMessage());
        assertTrue(error.getMessage().contains("characters"), error.getMessage());
    }

    @Test
    void sameDiamondWithShortLinesStillExpands() throws IOException {
        IncludeGraph graph = diamond("x", 6);
        IncludeProcessor processor = new IncludeProcessor(graph).setMaxExpandedChars(10_000);

        ImmutableList<String> expanded = processor.getIncludedFile(packPath("/shaders/a.fsh"));
        assertEquals(64, expanded.size());
        assertTrue(expanded.stream().allMatch("x"::equals));
    }

    @Test
    void repeatedIncludeChargedPerRepetition() throws IOException {
        write("/shaders/leaf.glsl", "x".repeat(100));
        write("/shaders/a.fsh", "#include \"leaf.glsl\"\n#include \"leaf.glsl\"");
        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.fsh")));
        assertTrue(graph.getFailures().isEmpty(), () -> graph.getFailures().toString());

        // One repetition is 101 joined characters and passes; both together are 202 and refuse.
        assertEquals(2, new IncludeProcessor(graph).setMaxExpandedChars(202)
                .getIncludedFile(packPath("/shaders/a.fsh")).size());
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new IncludeProcessor(graph).setMaxExpandedChars(150)
                        .getIncludedFile(packPath("/shaders/a.fsh")));
        assertTrue(error.getMessage().contains("characters"), error.getMessage());
    }

    @Test
    void exactlyAtCharCapPassesAndOneOverRefuses() throws IOException {
        write("/shaders/a.fsh", "x".repeat(99));
        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(packPath("/shaders/a.fsh")));
        assertTrue(graph.getFailures().isEmpty(), () -> graph.getFailures().toString());

        // 99 characters plus the newline the join appends.
        assertEquals(1, new IncludeProcessor(graph).setMaxExpandedChars(100)
                .getIncludedFile(packPath("/shaders/a.fsh")).size());
        assertThrows(IllegalStateException.class,
                () -> new IncludeProcessor(graph).setMaxExpandedChars(99)
                        .getIncludedFile(packPath("/shaders/a.fsh")));
    }

    @Test
    void lineCapBehaviourUnchanged() throws IOException {
        IncludeGraph graph = diamond("x", 6);
        IncludeProcessor processor = new IncludeProcessor(graph).setMaxExpandedLines(10);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> processor.getIncludedFile(packPath("/shaders/a.fsh")));
        assertTrue(error.getMessage().contains("expansion budget exceeded"), error.getMessage());
        assertTrue(error.getMessage().contains("lines"), error.getMessage());
    }
}
