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
 * A {@code shaders.properties} key no directive family claims used to vanish silently: a typo'd
 * name ({@code cloudz=}, {@code shdow.culling=}) read as applied while doing nothing, and the
 * pack author had no signal naming it. Unclaimed keys are now collected in file order and warned
 * once per key - the warn-once naming shape Custom Colors #2429 uses. Keys inside an inactive
 * preprocessor {@code #if} never reach the effective properties and must not be flagged, and
 * keys claimed by any dispatch helper (exact names, prefix families, and the raw-original pass
 * for {@code sliders}/{@code screen*}/{@code profile*}) must not warn.
 */
class ShaderPropertiesUnknownKeyContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unclaimedKeysAreCollectedInFileOrder(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                cloudz=fast
                shdow.culling=false
                clouds=fast
                sunz=true
                """);
        assertEquals(List.of("cloudz", "shdow.culling", "sunz"), properties.getUnknownKeys());
    }

    @Test
    void claimedDirectivesAcrossFamiliesDoNotWarn(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                texture.noise=noise.png
                clouds=fast
                dhClouds=off
                shadow.culling=true
                weather=none
                particles.ordering=after
                oldHandLight=true
                shadowTerrain=true
                scale.composite=0.5
                size.buffer.colortex0=4 4
                alphaTest.composite=GREATER 0.1
                blend.composite=off
                program.composite.enabled=true
                texture.deferred.mysampler=/tex.png
                flip.composite.colortex0=true
                variable.myvar=1.0
                uniform.myuni=1.0
                iris.features.required=PER_BUFFER_BLENDING
                sliders=FOO BAR
                profile.low=FOO:false
                profile2.med=BAR
                screen=FOO
                screen.colortex0=BAR
                screen.columns=2
                screen.colortex0.columns=1
                """);
        assertTrue(properties.getUnknownKeys().isEmpty(),
                "no claimed directive may appear in unknown keys, got " + properties.getUnknownKeys());
    }

    @Test
    void keyStrippedByInactivePreprocessorConditionIsNotJudged(@TempDir Path tempDir) {
        // `unknown.inactive` sits inside `#if 0`: it never reaches the effective properties, so
        // no handler could have claimed it - warning "unknown" would be wrong, the author wrote
        // a deliberately-disabled line. Only the active typo is collected.
        ShaderProperties properties = properties(tempDir, """
                #if 0
                unknown.inactive=yes
                #endif
                unknow.active=yes
                """);
        assertEquals(List.of("unknow.active"), properties.getUnknownKeys());
    }

    @Test
    void emptyPropertiesHaveNoUnknownKeys(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "").getUnknownKeys().isEmpty());
        assertTrue(ShaderProperties.empty().getUnknownKeys().isEmpty());
    }
}
