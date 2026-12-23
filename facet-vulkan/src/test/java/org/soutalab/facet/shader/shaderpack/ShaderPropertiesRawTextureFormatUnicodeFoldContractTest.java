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
 * {@code parseTextureDefinition} upper-cased the type, internal-format,
 * pixel-format and pixel-type tokens with {@code String.toUpperCase},
 * which also folds dotless-i (U+0131) to I and long-s (U+017F) to S, so
 * Unicode spellings of those tokens installed a raw texture instead of
 * dropping as an invalid format like any other mistyped token. Only
 * ASCII case folds now; plain and uppercase ASCII tokens still apply
 * in all three arities and typo tokens are unchanged.
 */
class ShaderPropertiesRawTextureFormatUnicodeFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeFormatTokensDoNotInstall(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                customTexture.alpha = tex/a.raw texture_1d rgba8_\\u017fnorm 16 red unsigned_byte
                customTexture.beta = tex/b.raw texture_2d rgba8 16 16 red_\\u0131nteger unsigned_byte
                customTexture.gamma = tex/c.raw texture_3d rgba8 16 16 16 red un\\u017figned_byte
                """);
        assertEquals(0, properties.getIrisCustomTextures().size(),
                "unicode-fold format tokens store nothing: " + properties.getIrisCustomTextures().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                customTexture.alpha = tex/a.raw texture_1d rgba8 16 red unsigned_byte
                customTexture.beta = tex/b.raw TEXTURE_2D RGBA8 16 16 RED UNSIGNED_BYTE
                customTexture.gamma = tex/c.raw texture_3d rgba8 16 16 16 red unsigned_byte
                customTexture.delta = tex/d.raw texture_2d junk 16 16 red unsigned_byte
                """);

        assertEquals(3, properties.getIrisCustomTextures().size(),
                "only the ASCII-token directives land: " + properties.getIrisCustomTextures().keySet());
        assertTrue(properties.getIrisCustomTextures().containsKey("alpha"));
        assertTrue(properties.getIrisCustomTextures().containsKey("beta"));
        assertTrue(properties.getIrisCustomTextures().containsKey("gamma"));
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
