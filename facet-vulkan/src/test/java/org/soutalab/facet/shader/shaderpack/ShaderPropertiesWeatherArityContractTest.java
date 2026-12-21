package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code weather} is exactly {@code <weather> [weatherParticles]},
 * but a third token only warned while the first two still applied -
 * the warn-then-apply shape the neighbouring alphaTest./scale./
 * blend. handlers already refuse. Extra tokens now refuse the whole
 * directive before either toggle is stored; one/two-token, any-case
 * and garbled-token behaviour is unchanged.
 */
class ShaderPropertiesWeatherArityContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void extraTokensRefuseTheWholeDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "weather=false true extra\n");

        assertEquals(OptionalBoolean.DEFAULT, properties.getWeather(),
                "extra token refuses weather instead of applying the first value");
        assertEquals(OptionalBoolean.DEFAULT, properties.getWeatherParticles(),
                "extra token refuses weatherParticles instead of applying the second value");
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused key is claimed, not unknown");
    }

    @Test
    void oneAndTwoTokenFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties one = properties(tempDir, "weather=false\n");
        assertEquals(OptionalBoolean.FALSE, one.getWeather());
        assertEquals(OptionalBoolean.DEFAULT, one.getWeatherParticles());

        ShaderProperties two = properties(tempDir, "WEATHER=1 TRUE\n");
        assertEquals(OptionalBoolean.TRUE, two.getWeather(), "any-case key and 1 land");
        assertEquals(OptionalBoolean.TRUE, two.getWeatherParticles(), "any-case second token lands");

        ShaderProperties garbled = properties(tempDir, "weather=maybe\n");
        assertEquals(OptionalBoolean.DEFAULT, garbled.getWeather(),
                "garbled token still warns and keeps the default");
        assertEquals(List.of(), garbled.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
