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
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A raw texture's declared type must match its arity's dimension
 * count (6 parts = 1D, 7 = 2D/RECTANGLE, 8 = 3D): a 6-part
 * {@code TEXTURE_2D} stored {@code sizeY=0} and a 7-part
 * {@code TEXTURE_3D} stored {@code sizeZ=0}, which only failed at
 * allocation, while extra dimensions on a 1D/2D form were silently
 * ignored. Mismatches log-and-drop at parse like the size seats.
 */
class ShaderPropertiesRawTextureArityContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void matchingTypeAndArityLandForEveryForm(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                customTexture.one = a.raw TEXTURE_1D RGBA8 16 RGBA UNSIGNED_BYTE
                customTexture.two = b.raw TEXTURE_2D RGBA8 16 8 RGBA UNSIGNED_BYTE
                customTexture.rect = r.raw TEXTURE_RECTANGLE RGBA8 16 8 RGBA UNSIGNED_BYTE
                customTexture.three = c.raw TEXTURE_3D RGBA8 16 8 4 RGBA UNSIGNED_BYTE
                """);
        assertEquals(4, p.getIrisCustomTextures().size());
        TextureDefinition.RawDefinition rect =
                assertInstanceOf(TextureDefinition.RawDefinition.class, p.getIrisCustomTextures().get("rect"));
        assertEquals(TextureType.TEXTURE_RECTANGLE, rect.getTarget());
        assertEquals(8, rect.getSizeY());
    }

    @Test
    void mismatchedTypeAndArityDropOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                customTexture.short2d = a.raw TEXTURE_2D RGBA8 16 RGBA UNSIGNED_BYTE
                customTexture.short3d = b.raw TEXTURE_3D RGBA8 16 8 RGBA UNSIGNED_BYTE
                customTexture.shortRect = c.raw TEXTURE_RECTANGLE RGBA8 16 RGBA UNSIGNED_BYTE
                customTexture.long1d = d.raw TEXTURE_1D RGBA8 16 8 RGBA UNSIGNED_BYTE
                customTexture.long2d = e.raw TEXTURE_2D RGBA8 16 8 4 RGBA UNSIGNED_BYTE
                customTexture.ok = ok.raw TEXTURE_2D RGBA8 4 4 RGBA UNSIGNED_BYTE
                """);
        assertEquals(1, p.getIrisCustomTextures().size(),
                "only the matching directive survives: " + p.getIrisCustomTextures().keySet());
        assertTrue(p.getIrisCustomTextures().containsKey("ok"));
        for (String bad : List.of("short2d", "short3d", "shortRect", "long1d", "long2d")) {
            assertFalse(p.getIrisCustomTextures().containsKey(bad), bad + " must be dropped");
        }
    }
}
