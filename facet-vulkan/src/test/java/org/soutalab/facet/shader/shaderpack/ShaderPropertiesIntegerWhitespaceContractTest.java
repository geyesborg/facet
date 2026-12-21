package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The integer directives ({@code fallbackTex}, {@code screen.columns}
 * and {@code screen.<name>.columns}) parsed the raw properties value,
 * so a trailing space or tab warned and kept the default while the
 * neighbouring boolean toggles strip their one token and the list
 * directives split theirs. The one integer token is stripped the
 * same way; garbage still warns and stores nothing.
 */
class ShaderPropertiesIntegerWhitespaceContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void fallbackTexAcceptsTrailingWhitespace(@TempDir Path tempDir) {
        assertEquals(2, properties(tempDir, "fallbackTex=2 \n").getFallbackTex());
        assertEquals(3, properties(tempDir, "fallbackTex=3\t\n").getFallbackTex());
        assertEquals(4, properties(tempDir, "fallbackTex=4\n").getFallbackTex());
    }

    @Test
    void screenColumnCountsAcceptTrailingWhitespace(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "screen.columns=3 \nscreen.Sub.columns=2\t\n");
        assertEquals(Optional.of(3), p.getMainScreenColumnCount());
        assertEquals(2, p.getSubScreenColumnCount().get("Sub"));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void garbageAndOutOfRangeCountsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "fallbackTex=two \nscreen.columns=3 4\nscreen.Bad.columns=0 \nscreen.Huge.columns=65\t\n");
        assertEquals(0, p.getFallbackTex(), "garbage integer keeps the default");
        assertEquals(Optional.empty(), p.getMainScreenColumnCount(),
                "a multi-token count still stores nothing");
        assertFalse(p.getSubScreenColumnCount().containsKey("Bad"),
                "a non-positive count still stores nothing");
        assertFalse(p.getSubScreenColumnCount().containsKey("Huge"),
                "an absurd count still stores nothing");
    }
}
