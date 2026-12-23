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
 * The absolute width/height/depth of an image directive (and the
 * depth of a relative 3D image) are plain integers, like the
 * relative-dimension/integer-directive siblings, but
 * Integer.parseInt also accepts a leading + (+64) and non-ASCII
 * digits (Arabic-Indic, fullwidth), installing the image and
 * spending one of the 16 slots instead of refusing log-and-drop
 * like other garbled dimensions. Plain forms keep applying and
 * zero/negative still refuse in the positive-dimension check.
 */
class ShaderPropertiesCustomImageAbsoluteDimensionNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaAndUnicodeSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("+64", "\u0666\u0664", "\uff16\uff14")) {
            ShaderProperties oneD = properties(tempDir,
                    "image.abs = absSampler rgba rgba16f float false false " + value + "\n");
            assertTrue(oneD.getCustomImages().isEmpty(), value);
            ShaderProperties twoD = properties(tempDir,
                    "image.abs = absSampler rgba rgba16f float false false 64 " + value + "\n");
            assertTrue(twoD.getCustomImages().isEmpty(), value);
            ShaderProperties relDepth = properties(tempDir,
                    "image.abs = absSampler rgba rgba16f float false true 0.5 0.25 " + value + "\n");
            assertTrue(relDepth.getCustomImages().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "image.abs = absSampler rgba rgba16f float false false 064 32 16\n");
        assertEquals(64, p.getCustomImages().get("abs").width());
        assertEquals(32, p.getCustomImages().get("abs").height());
        assertEquals(16, p.getCustomImages().get("abs").depth());
    }

    @Test
    void nonPositiveStillRefuses(@TempDir Path tempDir) {
        for (String value : List.of("0", "-1")) {
            ShaderProperties p = properties(tempDir,
                    "image.abs = absSampler rgba rgba16f float false false " + value + " 32\n");
            assertTrue(p.getCustomImages().isEmpty(), value);
        }
    }
}
