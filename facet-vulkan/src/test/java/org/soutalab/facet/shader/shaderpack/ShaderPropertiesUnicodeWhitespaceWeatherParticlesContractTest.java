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
 * {@code weather} stripped its value with {@code String.strip}
 * before splitting and {@code particles.ordering} trimmed with
 * {@code String.trim}, so Unicode-whitespace or FS-GS-RS-US padded
 * values landed as the canonical weather pair / particle ordering
 * even though properties whitespace is ASCII. Only ASCII
 * whitespace is stripped now (the existing {@code asciiStrip});
 * padded tokens warn and keep their defaults like garbage, and
 * canonical/case-folded/trailing-space forms are unchanged.
 */
class ShaderPropertiesUnicodeWhitespaceWeatherParticlesContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodePaddedWeatherTokensKeepDefault(@TempDir Path tempDir) {
        // The padding cases sit mid-line on purpose: the preprocessor's
        // cleanLines splits on Unicode line separators and trims line
        // ends (its documented \R contract), so a trailing \u2028 or a
        // trailing control char never reaches this layer as padding.
        ShaderProperties em = properties(tempDir, "weather=\u2003false true\u2003\n");
        assertEquals(OptionalBoolean.DEFAULT, em.getWeather(),
                "em-space padded weather keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, em.getWeatherParticles(),
                "em-space trailing weatherParticles keeps the default");
        assertEquals(List.of(), em.getUnknownKeys(), "claimed key must not warn as unknown");

        ShaderProperties ideo = properties(tempDir, "weather=\u30000\n");
        assertEquals(OptionalBoolean.DEFAULT, ideo.getWeather(),
                "ideographic-space padded weather keeps the default");

        ShaderProperties fs = properties(tempDir, "weather=\u001cfalse\n");
        assertEquals(OptionalBoolean.DEFAULT, fs.getWeather(),
                "FS padded weather keeps the default");

        ShaderProperties us = properties(tempDir, "weather=\u001f0\n");
        assertEquals(OptionalBoolean.DEFAULT, us.getWeather(),
                "US padded weather keeps the default");
    }

    @Test
    void controlPaddedParticleOrderingKeepsDefault(@TempDir Path tempDir) {
        ShaderProperties fs = properties(tempDir, "particles.ordering=\u001cbefore\n");
        assertEquals(Optional.empty(), fs.getParticleRenderingSettings(),
                "FS padded particle ordering stores nothing");
        assertEquals(List.of(), fs.getUnknownKeys(), "claimed key must not warn as unknown");

        ShaderProperties gs = properties(tempDir, "particles.ordering=\u001dafter\n");
        assertEquals(Optional.empty(), gs.getParticleRenderingSettings(),
                "GS padded particle ordering stores nothing");

        ShaderProperties soh = properties(tempDir, "particles.ordering=\u0001mixed\n");
        assertEquals(Optional.empty(), soh.getParticleRenderingSettings(),
                "SOH padded particle ordering stores nothing");

        ShaderProperties em = properties(tempDir, "particles.ordering=\u2003before\n");
        assertEquals(Optional.empty(), em.getParticleRenderingSettings(),
                "em-space padded particle ordering stores nothing");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties weather = properties(tempDir, "WEATHER=FALSE TRUE \n");
        assertEquals(OptionalBoolean.FALSE, weather.getWeather());
        assertEquals(OptionalBoolean.TRUE, weather.getWeatherParticles());

        ShaderProperties vt = properties(tempDir, "weather=false\u000b\n");
        assertEquals(OptionalBoolean.FALSE, vt.getWeather(), "VT padding still strips");

        ShaderProperties tabbed = properties(tempDir, "weather=1\t0\n");
        assertEquals(OptionalBoolean.TRUE, tabbed.getWeather());
        assertEquals(OptionalBoolean.FALSE, tabbed.getWeatherParticles());

        ShaderProperties ordering = properties(tempDir, "particles.ordering=BEFORE \n");
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE),
                ordering.getParticleRenderingSettings());

        ShaderProperties orderingVt = properties(tempDir, "particles.ordering=after\u000b\n");
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER),
                orderingVt.getParticleRenderingSettings(), "VT padding still strips");

        ShaderProperties garbled = properties(tempDir, "weather=maybe\nparticles.ordering=sideways\n");
        assertEquals(OptionalBoolean.DEFAULT, garbled.getWeather(),
                "garbled weather still warns and keeps the default");
        assertEquals(Optional.empty(), garbled.getParticleRenderingSettings(),
                "garbled particle ordering still stores nothing");
        assertEquals(List.of(), garbled.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
