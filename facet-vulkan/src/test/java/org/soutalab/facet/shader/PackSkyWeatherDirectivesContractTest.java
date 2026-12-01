package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.PackSkyWeatherDirectives;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the sky/weather display directives' ride from the pack's
 * {@code shaders.properties} to the execution plan (issue #441): the compiler
 * resolves {@code sun} / {@code moon} / {@code stars} / {@code sky} /
 * {@code weather} through {@code PackDirectives} into the plan's
 * {@link PackSkyWeatherDirectives}, the value the frame executor binds into
 * the Lane 2 windows. A pack declaring nothing keeps the vanilla features
 * all on - the directives' own parse defaults - so an undeclared pack's
 * frame is unchanged.
 */
class PackSkyWeatherDirectivesContractTest {

    private static final String SKY_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String SKY_FSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                gl_FragColor = vec4(texcoord, 0.0, 1.0);
            }
            """;

    private static final String POST_VSH = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            void main() {
                gl_FragColor = vec4(1.0);
            }
            """;

    private static PackSkyWeatherDirectives compileDirectives(
            Path tempDir, String properties) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        if (properties != null) {
            Files.writeString(shaders.resolve("shaders.properties"), properties,
                    StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("gbuffers_skytextured.vsh"), SKY_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_skytextured.fsh"), SKY_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            return compiled.executionPlan().skyWeatherDirectives();
        }
    }

    @Test
    void declaredTogglesReachThePlan(@TempDir Path tempDir) throws IOException {
        PackSkyWeatherDirectives directives = compileDirectives(tempDir, """
                sun = false
                moon = false
                stars = false
                sky = false
                weather = false
                """);
        assertEquals(new PackSkyWeatherDirectives(false, false, false, false, false),
                directives);
    }

    @Test
    void undeclaredPackKeepsEveryVanillaFeatureOn(@TempDir Path tempDir) throws IOException {
        assertEquals(PackSkyWeatherDirectives.DEFAULTS, compileDirectives(tempDir, null));
        assertEquals(PackSkyWeatherDirectives.DEFAULTS,
                compileDirectives(tempDir.resolve("second"), ""));
    }

    @Test
    void eachDeclarationLandsOnItsOwnComponent(@TempDir Path tempDir) throws IOException {
        assertEquals(new PackSkyWeatherDirectives(false, true, true, true, true),
                compileDirectives(tempDir.resolve("sun"), "sun = false\n"));
        assertEquals(new PackSkyWeatherDirectives(true, false, true, true, true),
                compileDirectives(tempDir.resolve("moon"), "moon = false\n"));
        assertEquals(new PackSkyWeatherDirectives(true, true, false, true, true),
                compileDirectives(tempDir.resolve("stars"), "stars = false\n"));
        assertEquals(new PackSkyWeatherDirectives(true, true, true, false, true),
                compileDirectives(tempDir.resolve("sky"), "sky = false\n"));
        assertEquals(new PackSkyWeatherDirectives(true, true, true, true, false),
                compileDirectives(tempDir.resolve("weather"), "weather = false\n"));
    }
}
