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
 * The {@code particles.before.deferred} handler only acted on
 * {@code true}, so an explicit {@code false} was silently
 * dropped: a later any-case duplicate key
 * ({@code PARTICLES.BEFORE.DEFERRED=false} after
 * {@code particles.before.deferred=true}, a distinct
 * Properties key) or a {@code false} after
 * {@code particles.ordering=before} left particles BEFORE
 * anyway. An explicit {@code false} now clears a BEFORE
 * ordering back to the absent/default state; an explicit
 * after/mixed ordering is not this directive's to undo.
 */
class ShaderPropertiesParticlesBeforeDeferredFalseContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void explicitFalseClearsBefore(@TempDir Path tempDir) {
        assertEquals(Optional.empty(), properties(tempDir,
                "particles.before.deferred=true\n"
                        + "PARTICLES.BEFORE.DEFERRED=false\n")
                .getParticleRenderingSettings(),
                "a later any-case explicit false clears the earlier true");
        assertEquals(Optional.empty(), properties(tempDir,
                "particles.ordering=before\n"
                        + "particles.before.deferred=false\n")
                .getParticleRenderingSettings(),
                "an explicit false clears an ordering=before");
        assertEquals(Optional.empty(), properties(tempDir,
                "particles.before.deferred=false\n")
                .getParticleRenderingSettings(),
                "a lone false stores no ordering");
    }

    @Test
    void otherFormsUnchanged(@TempDir Path tempDir) {
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE), properties(tempDir,
                "particles.before.deferred=true\n")
                .getParticleRenderingSettings(),
                "true still sets BEFORE");
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER), properties(tempDir,
                "particles.ordering=after\n"
                        + "particles.before.deferred=false\n")
                .getParticleRenderingSettings(),
                "false does not undo an explicit after ordering");
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE), properties(tempDir,
                "particles.before.deferred=false\n"
                        + "particles.ordering=before\n")
                .getParticleRenderingSettings(),
                "a later ordering=before still lands after a false");
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE), properties(tempDir,
                "particles.before.deferred=true\n"
                        + "PARTICLES.BEFORE.DEFERRED=garbage\n")
                .getParticleRenderingSettings(),
                "a garbled any-case token still warn-drops and keeps BEFORE");
        assertEquals(List.of(), properties(tempDir,
                "particles.before.deferred=true\n"
                        + "PARTICLES.BEFORE.DEFERRED=false\n").getUnknownKeys(),
                "both spellings are claimed, not unknown");
    }
}
