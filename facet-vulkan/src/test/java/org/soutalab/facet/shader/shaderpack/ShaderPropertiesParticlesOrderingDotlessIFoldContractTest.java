package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
 * {@code particles.ordering} upper-cased its value with
 * {@code String.toUpperCase(Locale.ROOT)} before
 * {@code ParticleRenderingSettings.valueOf}, which also folds
 * dotless-i (U+0131) to I, so a dotless-i spelling of {@code mixed}
 * installed MIXED instead of dropping as an unknown value like any
 * other mistyped ordering. The {@code particles.ordering} key beside
 * it is already ASCII-only. Only ASCII letters upper-case now;
 * plain/uppercase ASCII values still apply and typo values are
 * unchanged.
 */
class ShaderPropertiesParticlesOrderingDotlessIFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dotlessIMixedDoesNotInstall(@TempDir Path tempDir) {
        ShaderProperties dotless = properties(tempDir, "particles.ordering=m\u0131xed\n");
        assertEquals(Optional.empty(), dotless.getParticleRenderingSettings(),
                "dotless-i mixed stores nothing");
        assertEquals(List.of(), dotless.getUnknownKeys(), "claimed key must not warn as unknown");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE),
                properties(tempDir, "particles.ordering=before\n").getParticleRenderingSettings());
        assertEquals(Optional.of(ParticleRenderingSettings.MIXED),
                properties(tempDir, "particles.ordering=mixed\n").getParticleRenderingSettings());
        assertEquals(Optional.of(ParticleRenderingSettings.MIXED),
                properties(tempDir, "particles.ordering=MIXED\n").getParticleRenderingSettings());
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER),
                properties(tempDir, "particles.ordering=After \n").getParticleRenderingSettings());

        ShaderProperties garbled = properties(tempDir, "particles.ordering=sideways\n");
        assertEquals(Optional.empty(), garbled.getParticleRenderingSettings(),
                "garbled particle ordering still stores nothing");
        assertEquals(List.of(), garbled.getUnknownKeys(), "claimed key must not warn as unknown");
    }
}
