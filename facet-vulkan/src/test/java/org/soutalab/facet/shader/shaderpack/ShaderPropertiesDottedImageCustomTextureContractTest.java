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
 * A dotted name in image./customTexture. (image.foo.bar,
 * customTexture.foo.bar) stored the whole dotted name as the
 * image/sampler key - a phantom identifier no GLSL name lookup can
 * match, spending one of the 16 image slots or a custom-texture cap
 * slot - while empty names in both handlers already refused and
 * program.<name>.enabled refuses a dotted name. Named and any-case
 * prefix forms are unchanged; texture.<stage>.<sampler.extra>, which
 * truncates to the first sampler segment, is untouched.
 */
class ShaderPropertiesDottedImageCustomTextureContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedImageAndCustomTextureNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.foo.bar=mySampler rgba rgba16f float false false 64 64\n"
                        + "customTexture.foo.bar=/tex.png\n");

        assertTrue(properties.getCustomImages().isEmpty(), "dotted image names store nothing");
        assertTrue(properties.getIrisCustomTextures().isEmpty(),
                "dotted customTexture names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.myImage=mySampler rgba rgba16f float false false 64 64\n"
                        + "CUSTOMTEXTURE.myTex=/tex.png\n"
                        + "texture.deferred.mysampler.extra=/tex.png\n");

        assertEquals(1, properties.getCustomImages().size(), "named image form lands");
        assertEquals(1, properties.getIrisCustomTextures().size(),
                "any-case customTexture form lands");
        assertEquals(1, properties.getCustomTextures().size(),
                "texture dotted sampler form is untouched");
    }
}
