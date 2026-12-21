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
 * {@code image.=} and {@code customTexture.=} name nothing, but both
 * handlers stored them under the empty name: a phantom custom image
 * spending one of the 16 image slots, and a phantom sampler spending
 * a capped custom-texture slot before the name was ever judged.
 * Empty names are now refused log-and-drop, like the empty
 * profile/screen names; named images and textures (including
 * any-case prefixes) are unchanged.
 */
class ShaderPropertiesEmptyImageTextureNameContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedImagesAndTexturesLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.myImg = mySampler RGBA RGBA8 UNSIGNED_BYTE true false 64 64
                IMAGE.otherImg = otherSampler RGBA RGBA8 UNSIGNED_BYTE true false 32 32
                customTexture.myTex = textures/my.png
                CUSTOMTEXTURE.otherTex = textures/other.png
                """);

        assertTrue(properties.getCustomImages().containsKey("myImg"),
                "named image lands: " + properties.getCustomImages().keySet());
        assertTrue(properties.getCustomImages().containsKey("otherImg"),
                "any-case prefix named image lands: " + properties.getCustomImages().keySet());
        assertTrue(properties.getIrisCustomTextures().containsKey("myTex"),
                "named custom texture lands: " + properties.getIrisCustomTextures().keySet());
        assertTrue(properties.getIrisCustomTextures().containsKey("otherTex"),
                "any-case prefix named custom texture lands: "
                        + properties.getIrisCustomTextures().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void emptyImageAndTextureNamesAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image. = mySampler RGBA RGBA8 UNSIGNED_BYTE true false 64 64
                IMAGE. = otherSampler RGBA RGBA8 UNSIGNED_BYTE true false 32 32
                customTexture. = textures/my.png
                CUSTOMTEXTURE. = textures/other.png
                image.myImg = mySampler RGBA RGBA8 UNSIGNED_BYTE true false 64 64
                customTexture.myTex = textures/my.png
                """);

        assertFalse(properties.getCustomImages().containsKey(""),
                "no phantom empty-name custom image: " + properties.getCustomImages().keySet());
        assertFalse(properties.getIrisCustomTextures().containsKey(""),
                "no phantom empty-name sampler: " + properties.getIrisCustomTextures().keySet());
        assertEquals(1, properties.getCustomImages().size(),
                "only the well-formed image lands: " + properties.getCustomImages().keySet());
        assertEquals(1, properties.getIrisCustomTextures().size(),
                "only the well-formed custom texture lands: "
                        + properties.getIrisCustomTextures().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused keys are claimed, not unknown");
    }
}
