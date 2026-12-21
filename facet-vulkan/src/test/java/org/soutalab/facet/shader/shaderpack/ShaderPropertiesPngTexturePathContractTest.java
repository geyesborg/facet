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
 * The PNG form of {@code customTexture.<name>} and
 * {@code texture.<stage>.<sampler>} stored the raw value as the
 * texture path: an empty value landed as a phantom empty-path
 * texture (spending a custom-texture cap slot) and a trailing
 * space stayed part of a dead path, while the raw forms take the
 * stripped first token. Empty PNG paths are now refused
 * log-and-drop before the cap is spent and named paths land
 * stripped, like the empty {@code texture.noise} path.
 */
class ShaderPropertiesPngTexturePathContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedPathsLandStripped(@TempDir Path tempDir) {
        // Explicit strings: a text block would strip the trailing
        // padding these lines exist to carry.
        ShaderProperties properties = properties(tempDir,
                "customTexture.lut = textures/lut.png   \n"
                        + "CUSTOMTEXTURE.lut2 = textures/lut2.png\t\n"
                        + "texture.deferred.colortex0 = textures/lut3.png  \n");

        assertEquals(2, properties.getIrisCustomTextures().size(),
                "named custom textures land: " + properties.getIrisCustomTextures().keySet());
        assertEquals("textures/lut.png", properties.getIrisCustomTextures().get("lut").getName(),
                "named customTexture path lands stripped");
        assertEquals("textures/lut2.png", properties.getIrisCustomTextures().get("lut2").getName(),
                "any-case customTexture path lands stripped");
        assertEquals(1, properties.getCustomTexturePatching().size(),
                "named stage texture lands: " + properties.getCustomTexturePatching().keySet());
        assertEquals("textures/lut3.png",
                properties.getCustomTextures().values().iterator().next().values().iterator().next().getName(),
                "named stage texture path lands stripped");
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void emptyPathsAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                customTexture.empty =
                customTexture.blank =
                texture.deferred.colortex0 =
                texture.composite.colortex1 =
                customTexture.good = textures/good.png
                texture.deferred.colortex2 = textures/good2.png
                """);

        assertEquals(1, properties.getIrisCustomTextures().size(),
                "only the well-formed custom texture lands: "
                        + properties.getIrisCustomTextures().keySet());
        assertTrue(properties.getIrisCustomTextures().containsKey("good"),
                "well-formed custom texture lands");
        assertEquals(1, properties.getCustomTexturePatching().size(),
                "only the well-formed stage texture lands: "
                        + properties.getCustomTexturePatching().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused keys are claimed, not unknown");
    }
}
