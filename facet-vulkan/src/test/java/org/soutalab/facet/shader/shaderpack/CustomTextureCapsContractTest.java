package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;

import com.google.common.collect.ImmutableList;

/**
 * Custom texture directives have two caps because each accepted
 * {@code texture.<stage>.<name>} or {@code customTexture.<name>} line becomes
 * one retained texture copy per sampler: a count cap at parse in
 * {@link ShaderProperties} and an aggregate byte cap at load in
 * {@link ShaderPack}. Without them, 10k samplers over a 1 MiB PNG retain
 * ~10 GiB. The first directives in file order are kept; a texture that would
 * push the retained bytes past the budget is dropped like a failed read.
 */
class CustomTextureCapsContractTest {

    private static final String VSH = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FSH = "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    private static int acceptedCount(ShaderProperties p) {
        int count = p.getIrisCustomTextures().size();
        for (Object2ObjectMap<String, ?> stage : p.getCustomTextures().values()) {
            count += stage.size();
        }
        return count;
    }

    private static Object2ObjectMap<String, CustomTextureData> stageData(ShaderPack pack, TextureStage stage) {
        return pack.getCustomTextureDataMap().get(stage);
    }

    @Test
    void countCapKeepsTheFirstDirectivesAcrossBothFamilies(@TempDir Path tempDir) {
        // 700 texture.* + 700 customTexture.* = 1400 > MAX_CUSTOM_TEXTURES:
        // the shared counter admits the first 1024 in file order only.
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 700; i++) {
            sb.append("texture.gbuffers.s").append(i).append(" = a.png\n");
        }
        for (int i = 0; i < 700; i++) {
            sb.append("customTexture.c").append(i).append(" = a.png\n");
        }
        ShaderProperties p = properties(tempDir, sb.toString());

        Object2ObjectMap<String, ?> stage = p.getCustomTextures().get(TextureStage.GBUFFERS_AND_SHADOW);
        assertEquals(700, stage.size(), "all texture.* directives fit under the cap");
        assertEquals(ShaderProperties.MAX_CUSTOM_TEXTURES - 700, p.getIrisCustomTextures().size(),
                "customTexture.* fills only the slots texture.* left");
        assertEquals(ShaderProperties.MAX_CUSTOM_TEXTURES, acceptedCount(p));
        assertTrue(p.getIrisCustomTextures().containsKey("c" + (ShaderProperties.MAX_CUSTOM_TEXTURES - 701)),
                "the last admitted directive lands");
        assertFalse(p.getIrisCustomTextures().containsKey("c" + (ShaderProperties.MAX_CUSTOM_TEXTURES - 700)),
                "the first directive past the cap is dropped");
        // A dropped directive must not leave a sampler-renaming patch behind.
        assertEquals(stage.size(), p.getCustomTexturePatching().size());
    }

    @Test
    void underCapFilesAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                texture.gbuffers.a = a.png
                customTexture.b = b.png
                customTexture.raw = r.raw TEXTURE_2D RGBA8 4 4 RGBA UNSIGNED_BYTE
                """);
        assertEquals(3, acceptedCount(p));
        assertEquals(1, p.getCustomTextures().get(TextureStage.GBUFFERS_AND_SHADOW).size());
        assertEquals(2, p.getIrisCustomTextures().size());
    }

    @Test
    void byteCapDropsOnlyTheTexturesThatDoNotFit(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"), VSH);
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);
        Files.write(shaders.resolve("a.png"), new byte[10]);
        Files.write(shaders.resolve("big.png"), new byte[100]);
        Files.write(shaders.resolve("b.png"), new byte[10]);
        Files.write(shaders.resolve("c.png"), new byte[10]);
        Files.writeString(shaders.resolve("shaders.properties"), """
                texture.gbuffers.a = a.png
                texture.gbuffers.big = big.png
                texture.gbuffers.b = b.png
                customTexture.c = c.png
                """);

        // Budget 30: a(10) lands, big(100) does not fit and is dropped,
        // b(10) and c(10) land behind it -> 30 retained of 130 offered.
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of(), 30);

        Object2ObjectMap<String, CustomTextureData> stage = stageData(pack, TextureStage.GBUFFERS_AND_SHADOW);
        assertNotNull(stage);
        assertEquals(2, stage.size());
        assertTrue(stage.containsKey("customtex0"), "first texture stays");
        assertFalse(stage.containsKey("customtex1"), "the oversized middle texture is dropped");
        assertTrue(stage.containsKey("customtex2"), "a later texture that fits still loads");
        assertTrue(pack.getIrisCustomTextureDataMap().containsKey("c"),
                "the byte budget is shared across both data maps");
        assertEquals(1, pack.getIrisCustomTextureDataMap().size());
    }

    @Test
    void byteCapExhaustionKeepsNothingFurther(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"), VSH);
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);
        Files.write(shaders.resolve("a.png"), new byte[20]);
        Files.write(shaders.resolve("b.png"), new byte[5]);
        Files.writeString(shaders.resolve("shaders.properties"), """
                texture.gbuffers.a = a.png
                customTexture.b = b.png
                customTexture.lm = minecraft:dynamic/lightmap_1
                """);

        // a(20) exactly fills budget 20; b(5) cannot fit. The lightmap
        // marker holds no pixel copy and costs nothing against the cap.
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of(), 20);

        Object2ObjectMap<String, CustomTextureData> stage = stageData(pack, TextureStage.GBUFFERS_AND_SHADOW);
        assertEquals(1, stage.size());
        assertFalse(pack.getIrisCustomTextureDataMap().containsKey("b"));
        assertTrue(pack.getIrisCustomTextureDataMap().containsKey("lm"));
    }
}
