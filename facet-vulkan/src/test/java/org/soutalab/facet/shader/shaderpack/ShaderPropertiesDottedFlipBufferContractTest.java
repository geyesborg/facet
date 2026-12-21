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
 * A dotted buffer segment in flip. (flip.composite.colortex0.foo)
 * keyed the explicit-flip map by a name no buffer lookup can match -
 * the phantom-entry shape the dotted scale./size.buffer./alphaTest./
 * indirect. names already refuse. Only the flip handler refuses here,
 * so texture.<stage>.<sampler> dotted sampler names in the shared
 * two-arg handler stay untouched; named and dimension-qualified
 * pass forms are unchanged.
 */
class ShaderPropertiesDottedFlipBufferContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedFlipBufferNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip.composite.colortex0.foo=false\n"
                        + "flip.deferred.colortex1.bar=true\n");

        assertTrue(properties.getExplicitFlips().isEmpty(), "dotted flip buffer names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndDimensionQualifiedFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip.composite.colortex0=false\n"
                        + "flip.world0/composite.colortex1=true\n"
                        + "texture.deferred.mysampler.extra=/tex.png\n");

        assertEquals(2, properties.getExplicitFlips().size(),
                "named and dimension-qualified flip forms land");
        assertEquals(1, properties.getCustomTextures().size(),
                "texture dotted sampler form is untouched");
    }
}
