package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.TextureDefinition;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * Raw {@code customTexture.} / {@code texture.<stage>.} directives: a zero or
 * negative size for the declared arity (6 = 1D, 7 = 2D, 8 = 3D parts) is
 * log-and-dropped at parse like the {@code image.*} form, instead of being
 * stored and only failing at allocation, and any run of whitespace (double
 * space, tab) separates the fields instead of shifting them.
 */
class ShaderPropertiesRawTextureSizeContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void validRawFormsLandForEveryArity(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                customTexture.one = a.raw TEXTURE_1D RGBA8 16 RGBA UNSIGNED_BYTE
                customTexture.two = b.raw TEXTURE_2D RGBA8 16 8 RGBA UNSIGNED_BYTE
                customTexture.three = c.raw TEXTURE_3D RGBA8 16 8 4 RGBA UNSIGNED_BYTE
                """);
        assertEquals(3, p.getIrisCustomTextures().size());
        TextureDefinition.RawDefinition two =
                assertInstanceOf(TextureDefinition.RawDefinition.class, p.getIrisCustomTextures().get("two"));
        assertEquals(16, two.getSizeX());
        assertEquals(8, two.getSizeY());
    }

    @Test
    void zeroOrNegativeSizeIsDroppedAtParse(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                customTexture.a1 = a.raw TEXTURE_1D RGBA8 0 RGBA UNSIGNED_BYTE
                customTexture.a2 = a.raw TEXTURE_1D RGBA8 -4 RGBA UNSIGNED_BYTE
                customTexture.b1 = b.raw TEXTURE_2D RGBA8 0 -4 RGBA UNSIGNED_BYTE
                customTexture.b2 = b.raw TEXTURE_2D RGBA8 16 0 RGBA UNSIGNED_BYTE
                customTexture.b3 = b.raw TEXTURE_2D RGBA8 -1 8 RGBA UNSIGNED_BYTE
                customTexture.c1 = c.raw TEXTURE_3D RGBA8 16 8 0 RGBA UNSIGNED_BYTE
                customTexture.c2 = c.raw TEXTURE_3D RGBA8 16 -8 4 RGBA UNSIGNED_BYTE
                customTexture.c3 = c.raw TEXTURE_3D RGBA8 0 8 4 RGBA UNSIGNED_BYTE
                customTexture.ok = ok.raw TEXTURE_2D RGBA8 4 4 RGBA UNSIGNED_BYTE
                """);
        assertEquals(1, p.getIrisCustomTextures().size(), "only the positive-size line survives");
        assertTrue(p.getIrisCustomTextures().containsKey("ok"));
        for (String bad : List.of("a1", "a2", "b1", "b2", "b3", "c1", "c2", "c3")) {
            assertFalse(p.getIrisCustomTextures().containsKey(bad), bad + " must be dropped");
        }
    }

    @Test
    void doubleSpaceAndTabSeparateFieldsLikeSingleSpace(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "customTexture.spaced = b.raw  TEXTURE_2D   RGBA8 16\t8 RGBA  UNSIGNED_BYTE\n"
                        + "customTexture.badSpaced = b.raw  TEXTURE_2D RGBA8 0\t-4 RGBA UNSIGNED_BYTE\n");
        TextureDefinition.RawDefinition spaced =
                assertInstanceOf(TextureDefinition.RawDefinition.class, p.getIrisCustomTextures().get("spaced"));
        assertEquals(16, spaced.getSizeX());
        assertEquals(8, spaced.getSizeY());
        assertFalse(p.getIrisCustomTextures().containsKey("badSpaced"),
                "the size check applies to the whitespace-tolerant form too");
    }

    @Test
    void pngPathStillLands(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "customTexture.noise = textures/noise.png\n");
        assertInstanceOf(TextureDefinition.PNGDefinition.class, p.getIrisCustomTextures().get("noise"));
    }
}
