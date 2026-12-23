package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The integer directives ({@code fallbackTex}, {@code screen.columns}
 * and {@code screen.<name>.columns}) write plain integers, like the
 * {@code size.buffer}/PackFont-width siblings, but
 * {@code Integer.parseInt} also accepts a leading {@code +}
 * ({@code +3}) and non-ASCII digits (Arabic-Indic, fullwidth),
 * installing each as the canonical value instead of refusing
 * log-and-drop like other garbled integers. Plain forms keep
 * applying, and the column-count range refusal is unchanged.
 */
class ShaderPropertiesIntegerNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaAndUnicodeSpellingsStayRefused(@TempDir Path tempDir) {
        for (String contents : List.of(
                "screen.columns = +3\n",
                "screen.Sub.columns = +2\n",
                "fallbackTex = +1\n",
                "screen.columns = \u0663\n",
                "screen.columns = \uff13\n",
                "fallbackTex = \u0661\n")) {
            ShaderProperties p = properties(tempDir, contents);
            assertTrue(p.getMainScreenColumnCount().isEmpty(), contents);
            assertTrue(p.getSubScreenColumnCount().isEmpty(), contents);
            assertEquals(0, p.getFallbackTex(), contents);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                screen.columns = 3
                screen.Sub.columns = 02
                fallbackTex = -1
                """);

        assertEquals(3, p.getMainScreenColumnCount().orElseThrow());
        assertEquals(2, p.getSubScreenColumnCount().get("Sub"));
        assertEquals(-1, p.getFallbackTex());
    }

    @Test
    void rangeAndGarbageStillRefuse(@TempDir Path tempDir) {
        for (String value : List.of("0", "-1", "65", "99999999999999999999", "three")) {
            ShaderProperties p = properties(tempDir, "screen.columns = " + value + "\n");
            assertTrue(p.getMainScreenColumnCount().isEmpty(), value);
        }
    }
}
