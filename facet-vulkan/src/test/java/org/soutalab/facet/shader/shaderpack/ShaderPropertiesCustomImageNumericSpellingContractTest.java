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
 * The relative width/height of an {@code image.<name>} directive are
 * plain decimal, like the alphaTest/scale siblings, but
 * {@code Float.parseFloat} also accepts Java spellings: an
 * {@code f}/{@code d} suffix ({@code 0.5f}), a hex float
 * ({@code 0x1.0p-1}) and a leading {@code +} ({@code +0.5})
 * installed as the canonical image, spending one of the 16 slots,
 * instead of refusing log-and-drop like other garbled dimensions.
 * Plain forms keep applying and NaN/Infinity/zero/negative still
 * refuse in the finite/positive dimension check.
 */
class ShaderPropertiesCustomImageNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("0.5f", "0.5d", "0x1.0p-1", "+0.5")) {
            ShaderProperties p = properties(tempDir,
                    "image.rel = relSampler rgba rgba16f float false true " + value + " 0.25\n");
            assertTrue(p.getCustomImages().isEmpty(), value);
            ShaderProperties q = properties(tempDir,
                    "image.rel = relSampler rgba rgba16f float false true 0.5 " + value + " 16\n");
            assertTrue(q.getCustomImages().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "image.rel = relSampler rgba rgba16f float false true 0.5 .25\n");
        assertEquals(0.5f, p.getCustomImages().get("rel").relativeWidth());
        assertEquals(0.25f, p.getCustomImages().get("rel").relativeHeight());

        ShaderProperties q = properties(tempDir,
                "image.rel = relSampler rgba rgba16f float false true 5e-1 1.5 16\n");
        assertEquals(0.5f, q.getCustomImages().get("rel").relativeWidth());
        assertEquals(1.5f, q.getCustomImages().get("rel").relativeHeight());
        assertEquals(16, q.getCustomImages().get("rel").depth());
    }

    @Test
    void nonFiniteOrNonPositiveStillRefuses(@TempDir Path tempDir) {
        for (String value : List.of("NaN", "Infinity", "-Infinity", "1e999", "0", "-0.5")) {
            ShaderProperties p = properties(tempDir,
                    "image.rel = relSampler rgba rgba16f float false true " + value + " 0.25\n");
            assertTrue(p.getCustomImages().isEmpty(), value);
        }
    }
}
