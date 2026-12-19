package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A shader source saved with a UTF-8 byte order mark decodes to a leading U+FEFF, which is
 * not whitespace. It stayed in front of the first line, so a BOM file's first-line
 * {@code #include} never entered the graph (the preprocessor then failed on it) and a
 * first-line {@code #define} option went undiscovered. One leading mark is now removed on
 * read; a mark anywhere else is left alone.
 */
class IncludeGraphBomContractTest {

    private static void writeBom(Path root, String name, String text) throws IOException {
        Files.write(root.resolve(name), ("\uFEFF" + text).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aBomFirstLineIncludeEntersTheGraph(@TempDir Path tempDir) throws IOException {
        writeBom(tempDir, "a.glsl", "#include \"b.glsl\"\nvoid main() {}\n");
        Files.writeString(tempDir.resolve("b.glsl"), "// leaf\n");

        IncludeGraph graph = new IncludeGraph(tempDir,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/a.glsl")));

        assertEquals(2, graph.getNodes().size(), "the BOM include is followed");
        assertTrue(graph.getFailures().isEmpty());
        assertEquals("#include \"b.glsl\"",
                graph.getNodes().get(AbsolutePackPath.fromAbsolutePath("/a.glsl")).getLines().get(0));
    }

    @Test
    void aBomFirstLineDefineIsDiscoveredAsAnOption(@TempDir Path tempDir) throws IOException {
        writeBom(tempDir, "a.glsl", "#define BOM_OPTION\n#ifdef BOM_OPTION\n#endif\nvoid main() {}\n");

        IncludeGraph graph = new IncludeGraph(tempDir,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/a.glsl")));
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());

        assertTrue(options.getOptionSet().getBooleanOptions().containsKey("BOM_OPTION"));
    }

    @Test
    void filesWithoutABomAndAMarkMidFileAreUnchanged(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("a.glsl"), "#include \"b.glsl\"\n// mid \uFEFF mark\n");
        Files.writeString(tempDir.resolve("b.glsl"), "#define PLAIN_OPTION\n#ifdef PLAIN_OPTION\n#endif\n");

        IncludeGraph graph = new IncludeGraph(tempDir,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/a.glsl")));

        assertEquals(2, graph.getNodes().size());
        assertTrue(graph.getNodes().get(AbsolutePackPath.fromAbsolutePath("/a.glsl")).getLines().get(1)
                .contains("\uFEFF"), "only a leading mark is removed");
        assertTrue(new ShaderPackOptions(graph, Map.of()).getOptionSet().getBooleanOptions()
                .containsKey("PLAIN_OPTION"));
    }
}
