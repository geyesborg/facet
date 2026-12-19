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
 * Empty whitespaced-list directives ({@code screen =},
 * {@code iris.features.required =}, ...) must mean an empty list, not
 * one phantom empty element: {@code "".split(" +")} is {@code [""]},
 * which hid every option behind an empty main-screen row and
 * registered a phantom {@code ""} feature flag.
 */
class ShaderPropertiesEmptyListContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void emptyDirectivesYieldEmptyListsNotPhantomElement(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                screen =
                screen.sub =
                iris.features.required =
                iris.features.optional =
                sliders =
                profile.empty =
                profile2.empty =
                """);

        assertTrue(properties.getMainScreenOptions().isPresent(),
                "an explicit empty screen stays present (empty screen, not the * fallback)");
        assertEquals(List.of(), properties.getMainScreenOptions().orElseThrow());
        assertEquals(List.of(), properties.getSubScreenOptions().get("sub"));
        assertEquals(List.of(), properties.getRequiredFeatureFlags(),
                "no phantom \"\" flag to resolve to UNKNOWN and warn about");
        assertEquals(List.of(), properties.getOptionalFeatureFlags());
        assertEquals(List.of(), properties.getSliderOptions());
        // profile.*/profile2.* share the prefixed handler, so their empty
        // values are empty lists too; whether an empty profile should be
        // registered at all is a separate seat, unchanged here.
        assertEquals(List.of(), properties.getProfiles().get("empty"));
        assertEquals(List.of(), properties.getProfiles2().get("empty"));
    }

    @Test
    void nonEmptyListsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                screen = \\ FOO [BAR] *
                screen.sub = BAZ  QUX
                iris.features.required = TESSELLATION_SHADERS CUSTOM_IMAGES
                iris.features.optional = COMPUTE_SHADERS
                sliders = FOO
                profile.high = FOO BAR
                """);

        assertEquals(List.of("FOO", "[BAR]", "*"),
                properties.getMainScreenOptions().orElseThrow());
        assertEquals(List.of("BAZ", "QUX"), properties.getSubScreenOptions().get("sub"));
        assertEquals(List.of("TESSELLATION_SHADERS", "CUSTOM_IMAGES"),
                properties.getRequiredFeatureFlags());
        assertEquals(List.of("COMPUTE_SHADERS"), properties.getOptionalFeatureFlags());
        assertEquals(List.of("FOO"), properties.getSliderOptions());
        assertEquals(List.of("FOO", "BAR"), properties.getProfiles().get("high"));
    }
}
