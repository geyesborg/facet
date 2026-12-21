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
 * A whitespace-bearing image/customTexture name (image.foo\ bar,
 * customTexture.foo\ bar - an escaped space in the properties key)
 * stored a phantom custom image/sampler no GLSL identifier lookup
 * can match, spending a capped slot, while empty, dotted and slash
 * names already refuse. Named and any-case forms are unchanged.
 */
class ShaderPropertiesWhitespaceImageNameContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceImageNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.foo\\ bar = none rgba rgba16f float false false 64 64\n"
                        + "image.foo\\tbar = none rgba rgba16f float false false 64 64\n"
                        + "customTexture.foo\\ bar = textures/foo.png\n"
                        + "customTexture.foo\\tbar = textures/foo.png\n");

        assertEquals(0, properties.getCustomImages().size(), "whitespace image names land nothing");
        assertEquals(0, properties.getIrisCustomTextures().size(),
                "whitespace customTexture names land nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.foo = none rgba rgba16f float false false 64 64\n"
                        + "IMAGE.bar = none rgba rgba16f float false false 64 64\n"
                        + "customTexture.foo = textures/foo.png\n"
                        + "CUSTOMTEXTURE.bar = textures/bar.png\n");

        assertEquals(2, properties.getCustomImages().size(), "named and any-case image forms land");
        assertEquals(2, properties.getIrisCustomTextures().size(),
                "named and any-case customTexture forms land");
    }
}
