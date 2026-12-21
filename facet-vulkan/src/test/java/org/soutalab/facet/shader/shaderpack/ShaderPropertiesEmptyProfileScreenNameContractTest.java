package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * {@code profile.=}, {@code profile2.=} and {@code screen.=} name
 * nothing, but the prefixed list handler stored them under the empty
 * name: a phantom profile or sub-screen no menu entry can select.
 * {@code screen..columns} fell through the affixed column handler
 * (empty name returned unhandled) into the {@code screen.} list
 * handler and landed as a phantom {@code ".columns"} sub-screen.
 * Empty names are now refused log-and-drop, like the malformed
 * {@code program.} keys; named profiles, screens and column counts
 * (including any-case prefixes) are unchanged.
 */
class ShaderPropertiesEmptyProfileScreenNameContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedProfilesAndScreensLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                profile.High = SHADOWS
                PROFILE2.Med = BLOOM
                screen.Sub = FOG
                screen.Sub.columns = 3
                screen.columns = 2
                """);

        assertEquals(List.of("SHADOWS"), properties.getProfiles().get("High"));
        assertEquals(List.of("BLOOM"), properties.getProfiles2().get("Med"));
        assertEquals(List.of("FOG"), properties.getSubScreenOptions().get("Sub"));
        assertEquals(3, properties.getSubScreenColumnCount().get("Sub"));
        assertEquals(2, properties.getMainScreenColumnCount().orElse(-1));
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void emptyProfileAndScreenNamesAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                profile. = SHADOWS
                profile2. = BLOOM
                screen. = FOG
                profile.High = SHADOWS
                """);

        assertFalse(properties.getProfiles().containsKey(""),
                "no phantom empty-name profile: " + properties.getProfiles().keySet());
        assertFalse(properties.getProfiles2().containsKey(""),
                "no phantom empty-name profile2: " + properties.getProfiles2().keySet());
        assertFalse(properties.getSubScreenOptions().containsKey(""),
                "no phantom empty-name sub-screen: " + properties.getSubScreenOptions().keySet());
        assertTrue(properties.getProfiles().containsKey("High"),
                "the well-formed directive after the refused ones still lands");
    }

    @Test
    void emptyScreenColumnsNameDoesNotFallThrough(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                screen..columns = 3
                screen.Sub.columns = 4
                """);

        assertFalse(properties.getSubScreenOptions().containsKey(".columns"),
                "screen..columns must not land as a phantom sub-screen list: "
                        + properties.getSubScreenOptions().keySet());
        assertFalse(properties.getSubScreenColumnCount().containsKey(""),
                "no empty-name column count: " + properties.getSubScreenColumnCount().keySet());
        assertEquals(4, properties.getSubScreenColumnCount().get("Sub"));
    }
}
