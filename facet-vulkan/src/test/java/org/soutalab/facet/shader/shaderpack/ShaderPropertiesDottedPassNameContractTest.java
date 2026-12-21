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
 * A dotted name in scale./size.buffer./alphaTest./indirect.
 * (scale.composite.foo) keyed the override map by a name no program
 * or buffer lookup can match - the phantom-entry shape the empty
 * pass names already refuse, one segment later. program.<name>.enabled
 * refuses a dot in the program name and blend. routes dotted keys to
 * its per-buffer form, so only these four handlers refuse here;
 * named, dimension-qualified and per-buffer blend forms are unchanged.
 */
class ShaderPropertiesDottedPassNameContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedPassNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.composite.foo=0.5\n"
                        + "size.buffer.colortex0.foo=0.5 0.5\n"
                        + "alphaTest.composite.foo=off\n"
                        + "indirect.composite.foo=0 0\n");

        assertTrue(properties.getViewportScaleOverrides().isEmpty(), "dotted scale name stores nothing");
        assertTrue(properties.getTextureScaleOverrides().isEmpty(), "dotted size.buffer name stores nothing");
        assertTrue(properties.getAlphaTestOverrides().isEmpty(), "dotted alphaTest name stores nothing");
        assertTrue(properties.getIndirectPointers().isEmpty(), "dotted indirect name stores nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndDimensionQualifiedFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.composite=0.5\n"
                        + "scale.world0/deferred=0.5\n"
                        + "size.buffer.colortex0=0.5 0.5\n"
                        + "alphaTest.composite=off\n"
                        + "indirect.composite=0 0\n"
                        + "blend.composite.colortex0=off\n");

        assertEquals(2, properties.getViewportScaleOverrides().size(),
                "named and dimension-qualified scale names land");
        assertEquals(1, properties.getTextureScaleOverrides().size(), "named size.buffer lands");
        assertEquals(1, properties.getAlphaTestOverrides().size(), "named alphaTest lands");
        assertEquals(1, properties.getIndirectPointers().size(), "named indirect lands");
        assertEquals(1, properties.getBufferBlendOverrides().size(),
                "per-buffer blend dotted form is untouched");
    }
}
