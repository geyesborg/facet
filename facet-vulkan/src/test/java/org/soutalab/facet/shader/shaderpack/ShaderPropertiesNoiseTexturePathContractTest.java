package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code texture.noise} stored its value raw: an empty value landed
 * as {@code Optional.of("")} instead of no noise texture, and a
 * trailing space stayed part of a dead path, while the neighbouring
 * single-token directives strip their value. The path is now
 * stripped and an empty one refused log-and-drop, like the empty
 * profile/screen/image names; named paths are unchanged.
 */
class ShaderPropertiesNoiseTexturePathContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void namedPathsLandStripped(@TempDir Path tempDir) {
        ShaderProperties plain = properties(tempDir, "texture.noise = textures/noise.png\n");
        assertEquals(Optional.of("textures/noise.png"), plain.getNoiseTexturePath(),
                "named noise path lands");
        assertEquals(List.of(), plain.getUnknownKeys(), "claimed key must not warn as unknown");

        ShaderProperties padded = properties(tempDir, "TEXTURE.NOISE = textures/noise.png   \n");
        assertEquals(Optional.of("textures/noise.png"), padded.getNoiseTexturePath(),
                "any-case key lands and trailing padding is stripped");
        assertEquals(List.of(), padded.getUnknownKeys(), "claimed key must not warn as unknown");
    }

    @Test
    void emptyPathsAreRefused(@TempDir Path tempDir) {
        ShaderProperties empty = properties(tempDir, "texture.noise =\n");
        assertTrue(empty.getNoiseTexturePath().isEmpty(),
                "empty noise path stores nothing: " + empty.getNoiseTexturePath());
        assertEquals(List.of(), empty.getUnknownKeys(),
                "refused key is claimed, not unknown");

        ShaderProperties blank = properties(tempDir, "texture.noise =    \n");
        assertTrue(blank.getNoiseTexturePath().isEmpty(),
                "blank noise path stores nothing: " + blank.getNoiseTexturePath());
        assertEquals(List.of(), blank.getUnknownKeys(),
                "refused key is claimed, not unknown");
    }
}
