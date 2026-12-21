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
 * A slash in an image./customTexture. name (image.foo/bar,
 * customTexture.foo/) stored the whole slash-bearing name as the
 * image/sampler key - a phantom identifier no GLSL name lookup can
 * match, spending one of the 16 image slots or a custom-texture cap
 * slot - while empty and dotted names in both handlers already
 * refused. Unlike a pass name, an image/sampler identifier has no
 * dimension-qualified form, so any slash is malformed. Named and
 * any-case prefix forms are unchanged.
 */
class ShaderPropertiesSlashImageCustomTextureContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashImageAndCustomTextureNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.foo/bar=mySampler rgba rgba16f float false false 64 64\n"
                        + "image./foo=mySampler rgba rgba16f float false false 64 64\n"
                        + "customTexture.foo/bar=/tex.png\n"
                        + "customTexture.foo/=/tex.png\n");

        assertTrue(properties.getCustomImages().isEmpty(), "slash image names store nothing");
        assertTrue(properties.getIrisCustomTextures().isEmpty(),
                "slash customTexture names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.myImage=mySampler rgba rgba16f float false false 64 64\n"
                        + "CUSTOMTEXTURE.myTex=/tex.png\n");

        assertEquals(1, properties.getCustomImages().size(), "named image form lands");
        assertEquals(1, properties.getIrisCustomTextures().size(),
                "any-case customTexture form lands");
    }
}
