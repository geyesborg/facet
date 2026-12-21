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
 * An invalid raw texture definition (unknown format, non-positive
 * size, wrong arity) stored nothing but still spent one of the
 * 1024 custom-texture cap slots in both the texture. and
 * customTexture. handlers, so enough malformed lines dropped
 * later valid textures. The slot is now spent only on a
 * definition that actually stores; the PNG form, the valid raw
 * form and the cap itself are unchanged.
 */
class ShaderPropertiesInvalidRawTextureCapSlotContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void invalidRawDefinitionsDoNotSpendCapSlots(@TempDir Path tempDir) {
        StringBuilder contents = new StringBuilder();
        for (int i = 0; i < ShaderProperties.MAX_CUSTOM_TEXTURES; i++) {
            contents.append("customTexture.bad").append(i)
                    .append("=bad.bin TEXTURE_2D NOPE8 16 16 RGBA UNSIGNED_BYTE\n");
        }
        contents.append("customTexture.good=good.png\n");
        contents.append("texture.composite.mysampler=tex.png\n");

        ShaderProperties properties = properties(tempDir, contents.toString());

        assertTrue(properties.getIrisCustomTextures().containsKey("good"),
                "valid customTexture after invalid raw lines still lands");
        assertEquals(1, properties.getCustomTexturePatching().size(),
                "valid texture. after invalid raw lines still lands");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void validPngAndRawFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "customTexture.raw=raw.bin TEXTURE_2D RGBA8 16 16 RGBA UNSIGNED_BYTE\n"
                        + "customTexture.png=png.png\n"
                        + "texture.composite.samplerPng=tex.png\n"
                        + "texture.composite.samplerRaw=raw2.bin TEXTURE_2D RGBA8 16 16 RGBA UNSIGNED_BYTE\n");

        assertTrue(properties.getIrisCustomTextures().containsKey("raw"), "valid raw customTexture lands");
        assertTrue(properties.getIrisCustomTextures().containsKey("png"), "PNG customTexture lands");
        assertEquals(2, properties.getCustomTexturePatching().size(),
                "PNG and raw texture. forms both land");
    }

    @Test
    void capStillCountsValidDefinitions(@TempDir Path tempDir) {
        StringBuilder contents = new StringBuilder();
        for (int i = 0; i <= ShaderProperties.MAX_CUSTOM_TEXTURES; i++) {
            contents.append("customTexture.valid").append(i).append("=valid.png\n");
        }

        ShaderProperties properties = properties(tempDir, contents.toString());

        assertEquals(ShaderProperties.MAX_CUSTOM_TEXTURES, properties.getIrisCustomTextures().size(),
                "cap keeps the first valid definitions");
        assertFalse(properties.getIrisCustomTextures()
                        .containsKey("valid" + ShaderProperties.MAX_CUSTOM_TEXTURES),
                "definition past the cap still drops");
    }
}
