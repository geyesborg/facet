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
 * A whitespace-bearing texture.<stage>.<sampler> name
 * (texture.composite.foo\ bar - an escaped space in the
 * properties key) stored a phantom patching entry no GLSL
 * identifier lookup can match, spending a capped custom-texture
 * slot, while slash sampler names already refuse in that
 * handler. Named, dotted-truncated and any-case forms are
 * unchanged.
 */
class ShaderPropertiesWhitespaceTextureSamplerContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceTextureSamplerNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "texture.composite.foo\\ bar=textures/foo.png\n"
                        + "texture.composite.foo\\tbar=textures/foo.png\n"
                        + "TEXTURE.composite.foo\\ bar=textures/foo.png\n");

        assertEquals(Map.of(), properties.getCustomTexturePatching(),
                "whitespace sampler names land no patching entry");
        assertEquals(Map.of(), properties.getCustomTextures(),
                "whitespace sampler names land no texture");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedDottedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "texture.composite.colortex7=textures/a.png\n"
                        + "texture.deferred.foo.bar=textures/b.png\n"
                        + "TEXTURE.composite.other=textures/c.png\n");

        assertEquals(3, properties.getCustomTexturePatching().size(),
                "named, dotted-truncated and any-case forms land");
    }
}
