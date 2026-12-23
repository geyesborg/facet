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
 * {@code parseCustomImage} upper-cased the pixel-format, internal-format
 * and pixel-type tokens with {@code String.toUpperCase}, which also folds
 * dotless-i (U+0131) to I and long-s (U+017F) to S, so Unicode spellings
 * of those tokens installed a custom image instead of dropping as an
 * invalid format like any other mistyped token. Only ASCII case folds
 * now; plain and uppercase ASCII tokens still apply and typo tokens are
 * unchanged.
 */
class ShaderPropertiesCustomImageFormatUnicodeFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeFormatTokensDoNotInstall(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.alpha = samplerA red_\u0131nteger rgba8 unsigned_byte true false 16 16
                image.beta = samplerB red rgba8_\u017fnorm unsigned_byte true false 16 16
                image.gamma = samplerC red rgba8 un\u017figned_byte true false 16 16
                """);
        assertEquals(0, properties.getCustomImages().size(),
                "unicode-fold format tokens store nothing: " + properties.getCustomImages().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.alpha = samplerA RED_INTEGER RGBA8 UNSIGNED_BYTE true false 16 16
                image.beta = samplerB red rgba8 unsigned_byte true false 16 16
                image.gamma = samplerC junk rgba8 unsigned_byte true false 16 16
                """);

        assertEquals(2, properties.getCustomImages().size(),
                "only the ASCII-token directives land: " + properties.getCustomImages().keySet());
        assertTrue(properties.getCustomImages().containsKey("alpha"));
        assertTrue(properties.getCustomImages().containsKey("beta"));
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
