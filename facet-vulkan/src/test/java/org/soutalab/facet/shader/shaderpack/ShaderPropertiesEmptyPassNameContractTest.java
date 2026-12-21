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
 * {@code scale.}, {@code size.buffer.}, {@code alphaTest.},
 * {@code blend.} and {@code indirect.} name no pass, but each
 * handler keyed its override map by the empty string - a phantom
 * entry no program lookup can ever match. Empty pass names are
 * now refused log-and-drop, like the empty profile/screen/image
 * names; named passes (including any-case prefixes) are unchanged.
 */
class ShaderPropertiesEmptyPassNameContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedPassesLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                scale.composite = 0.5
                SIZE.BUFFER.colortex0 = 0.5 1.0
                alphaTest.gbuffers_terrain = GREATER 0.1
                blend.composite = off
                indirect.composite = 2 16
                """);

        assertTrue(properties.getViewportScaleOverrides().containsKey("composite"),
                "named scale lands: " + properties.getViewportScaleOverrides().keySet());
        assertTrue(properties.getTextureScaleOverrides().containsKey("colortex0"),
                "any-case prefix named size.buffer lands: "
                        + properties.getTextureScaleOverrides().keySet());
        assertTrue(properties.getAlphaTestOverrides().containsKey("gbuffers_terrain"),
                "named alphaTest lands: " + properties.getAlphaTestOverrides().keySet());
        assertTrue(properties.getBlendModeOverrides().containsKey("composite"),
                "named blend lands: " + properties.getBlendModeOverrides().keySet());
        assertTrue(properties.getIndirectPointers().containsKey("composite"),
                "named indirect lands: " + properties.getIndirectPointers().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void emptyPassNamesAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                scale. = 0.5
                SCALE. = 0.25
                size.buffer. = 0.5 1.0
                alphaTest. = GREATER 0.1
                blend. = off
                indirect. = 2 16
                scale.composite = 0.5
                size.buffer.colortex0 = 0.5 1.0
                alphaTest.gbuffers_terrain = GREATER 0.1
                blend.composite = off
                indirect.composite = 2 16
                """);

        assertFalse(properties.getViewportScaleOverrides().containsKey(""),
                "no phantom empty-pass scale: " + properties.getViewportScaleOverrides().keySet());
        assertFalse(properties.getTextureScaleOverrides().containsKey(""),
                "no phantom empty-pass size.buffer: "
                        + properties.getTextureScaleOverrides().keySet());
        assertFalse(properties.getAlphaTestOverrides().containsKey(""),
                "no phantom empty-pass alphaTest: " + properties.getAlphaTestOverrides().keySet());
        assertFalse(properties.getBlendModeOverrides().containsKey(""),
                "no phantom empty-pass blend: " + properties.getBlendModeOverrides().keySet());
        assertFalse(properties.getIndirectPointers().containsKey(""),
                "no phantom empty-pass indirect: " + properties.getIndirectPointers().keySet());
        assertEquals(1, properties.getViewportScaleOverrides().size(),
                "only the well-formed scale lands");
        assertEquals(1, properties.getTextureScaleOverrides().size(),
                "only the well-formed size.buffer lands");
        assertEquals(1, properties.getAlphaTestOverrides().size(),
                "only the well-formed alphaTest lands");
        assertEquals(1, properties.getBlendModeOverrides().size(),
                "only the well-formed blend lands");
        assertEquals(1, properties.getIndirectPointers().size(),
                "only the well-formed indirect lands");
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused keys are claimed, not unknown");
    }
}
