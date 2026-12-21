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
 * {@code texture.<stage>.} stored a phantom empty-sampler patching
 * entry (and spent a custom-texture cap slot), and
 * {@code flip..buffer} / {@code flip.<pass>.} stored phantom empty
 * pass/buffer flips no lookup can match. Empty two-arg segments are
 * now refused log-and-drop, like the empty profile/screen/image/pass
 * names; named segments, including any-case prefixes and dotted
 * sampler names, are unchanged.
 */
class ShaderPropertiesEmptyTwoArgSegmentContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedSegmentsLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                texture.deferred.colortex0 = textures/lut.png
                TEXTURE.composite.my.sampler = textures/lut2.png
                flip.composite.colortex0 = true
                FLIP.deferred.colortex1 = false
                """);

        assertEquals(2, properties.getCustomTexturePatching().size(),
                "named and dotted-sampler texture directives land: "
                        + properties.getCustomTexturePatching().keySet());
        assertTrue(properties.getExplicitFlips().containsKey("composite"),
                "named flip lands: " + properties.getExplicitFlips().keySet());
        assertTrue(properties.getExplicitFlips().get("composite").containsKey("colortex0"),
                "named flip buffer lands");
        assertTrue(properties.getExplicitFlips().containsKey("deferred"),
                "any-case prefix named flip lands: " + properties.getExplicitFlips().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void emptySegmentsAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                texture.deferred. = textures/lut.png
                texture..colortex0 = textures/lut.png
                texture.composite..sampler = textures/lut.png
                flip..colortex0 = true
                flip.composite. = true
                flip.. = true
                texture.deferred.colortex0 = textures/lut.png
                flip.composite.colortex0 = true
                """);

        assertEquals(1, properties.getCustomTexturePatching().size(),
                "only the well-formed texture directive lands: "
                        + properties.getCustomTexturePatching().keySet());
        assertFalse(properties.getExplicitFlips().containsKey(""),
                "no phantom empty-pass flip: " + properties.getExplicitFlips().keySet());
        assertEquals(1, properties.getExplicitFlips().size(),
                "only the well-formed flip pass lands");
        assertEquals(1, properties.getExplicitFlips().get("composite").size(),
                "only the well-formed flip buffer lands");
        assertFalse(properties.getExplicitFlips().get("composite").containsKey(""),
                "no phantom empty-buffer flip");
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused keys are claimed, not unknown");
    }
}
