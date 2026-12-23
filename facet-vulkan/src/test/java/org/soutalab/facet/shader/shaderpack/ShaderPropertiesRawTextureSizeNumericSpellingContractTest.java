package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The sizeX/sizeY/sizeZ of a raw texture definition are plain
 * integers, like the custom-image absolute-dimension siblings, but
 * Integer.parseInt also accepts a leading + (+64) and non-ASCII
 * digits (Arabic-Indic, fullwidth), installing the raw texture and
 * spending a capped custom-texture slot instead of refusing
 * log-and-drop like other garbled sizes. Plain forms keep applying
 * and zero/negative still refuse in the positive-size check.
 */
class ShaderPropertiesRawTextureSizeNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaAndUnicodeSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("+64", "\u0666\u0664", "\uff16\uff14")) {
            ShaderProperties oneD = properties(tempDir,
                    "customTexture.raw = data.bin TEXTURE_1D RGBA8 " + value + " RGBA UNSIGNED_BYTE\n");
            assertTrue(oneD.getIrisCustomTextures().isEmpty(), value);
            ShaderProperties twoD = properties(tempDir,
                    "customTexture.raw = data.bin TEXTURE_2D RGBA8 64 " + value + " RGBA UNSIGNED_BYTE\n");
            assertTrue(twoD.getIrisCustomTextures().isEmpty(), value);
            ShaderProperties threeD = properties(tempDir,
                    "customTexture.raw = data.bin TEXTURE_3D RGBA8 64 32 " + value + " RGBA UNSIGNED_BYTE\n");
            assertTrue(threeD.getIrisCustomTextures().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "customTexture.raw = data.bin TEXTURE_3D RGBA8 064 32 16 RGBA UNSIGNED_BYTE\n");
        TextureDefinition.RawDefinition raw =
                (TextureDefinition.RawDefinition) p.getIrisCustomTextures().get("raw");
        assertEquals(64, raw.getSizeX());
        assertEquals(32, raw.getSizeY());
        assertEquals(16, raw.getSizeZ());
    }

    @Test
    void nonPositiveStillRefuses(@TempDir Path tempDir) {
        for (String value : List.of("0", "-1")) {
            ShaderProperties p = properties(tempDir,
                    "customTexture.raw = data.bin TEXTURE_2D RGBA8 " + value + " 32 RGBA UNSIGNED_BYTE\n");
            assertTrue(p.getIrisCustomTextures().isEmpty(), value);
        }
    }
}
