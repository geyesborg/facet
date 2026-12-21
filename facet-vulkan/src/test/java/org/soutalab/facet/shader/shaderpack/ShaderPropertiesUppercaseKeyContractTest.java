package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Fixed known {@code shaders.properties} directive keys matched
 * exact-case only, so {@code CLOUDS=off}, {@code SUN=false}, or
 * {@code SLIDERS=...} were dropped as unknown keys with the default
 * kept, while the values already parse in any case
 * ({@code clouds=OFF}, {@code sun=TRUE}) and the neighbouring
 * known-key families (CIT/CTM/sky/colors) accept any-case keys.
 * The fixed known keys now parse in any case; prefixed families
 * keep their exact prefixes and names inside values keep their case.
 */
class ShaderPropertiesUppercaseKeyContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseScalarKeysParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                TEXTURE.NOISE=noise.png
                CLOUDS=off
                DhClouds=on
                SHADOW.CULLING=false
                WEATHER=false true
                PARTICLES.ORDERING=after
                FALLBACKTEX=3
                """);
        assertEquals(Optional.of("noise.png"), p.getNoiseTexturePath());
        assertEquals(CloudSetting.OFF, p.getCloudSetting());
        assertEquals(CloudSetting.FANCY, p.getDhCloudSetting());
        assertTrue(p.isShadowSafeZoneRequested());
        assertEquals(OptionalBoolean.FALSE, p.getWeather());
        assertEquals(OptionalBoolean.TRUE, p.getWeatherParticles());
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER), p.getParticleRenderingSettings());
        assertEquals(3, p.getFallbackTex());
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void uppercaseBooleanToggleKeysParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                SUN=false
                OldHandLight=true
                BACKFACE.CUTOUTMIPPED=false
                SHADOW.TERRAIN=true
                """);
        assertEquals(OptionalBoolean.FALSE, p.getSun());
        assertEquals(OptionalBoolean.TRUE, p.getOldHandLight());
        assertEquals(OptionalBoolean.FALSE, p.getBackFaceCutoutMipped());
        // shadowTerrain has no dot: SHADOW.TERRAIN is a different, unknown key.
        assertEquals(OptionalBoolean.DEFAULT, p.getShadowTerrain());
        assertEquals(List.of("SHADOW.TERRAIN"), p.getUnknownKeys());
    }

    @Test
    void uppercaseListAndScreenKeysKeepValueCase(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                IRIS.FEATURES.REQUIRED=FEATURE_A
                SLIDERS=BloomStrength
                SCREEN=BloomStrength
                SCREEN.COLUMNS=3
                """);
        assertEquals(List.of("FEATURE_A"), p.getRequiredFeatureFlags());
        assertEquals(List.of("BloomStrength"), p.getSliderOptions());
        assertTrue(p.isSliderOption("BloomStrength"));
        assertFalse(p.isSliderOption("bloomstrength"), "option names inside values keep their case");
        assertEquals(Optional.of(List.of("BloomStrength")), p.getMainScreenOptions());
        assertEquals(Optional.of(3), p.getMainScreenColumnCount());
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalSpellingsAndLaterLineWinsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "clouds=fast\nCLOUDS=off\nsun=true\ncloudz=fast\n");
        assertEquals(CloudSetting.OFF, p.getCloudSetting(), "later alternate spelling wins like a duplicate");
        assertEquals(OptionalBoolean.TRUE, p.getSun());
        assertEquals(List.of("cloudz"), p.getUnknownKeys(), "typo keys still warn as unknown");
    }
}
