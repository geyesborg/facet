package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;
import org.soutalab.facet.shader.shaderpack.texture.TextureFilteringData;

/**
 * A malformed, empty or wrong-typed texture {@code .mcmeta} logged "ignoring" but still aborted the
 * whole pack: only IOException was caught, and Gson's syntax and state errors are runtime
 * exceptions. Both texture sites now read the file through one helper that falls back to the
 * defaults on anything it cannot use.
 */
class TextureMcMetaContractTest {

    private static final String VSH = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FSH = "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    private static ShaderPack pack(Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"), VSH);
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);
        return new ShaderPack(shaders, Map.of(), List.of());
    }

    private static TextureFilteringData filtering(CustomTextureData data) {
        return ((CustomTextureData.PngData) data).getFilteringData();
    }

    private static void assertDefaults(TextureFilteringData data) {
        assertFalse(data.shouldBlur());
        assertFalse(data.shouldClamp());
    }

    @Test
    void aBadMcMetaBesideAPngLoadsWithDefaultFiltering(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        Files.write(shaders.resolve("tex.png"), new byte[] {1, 2, 3});
        for (String bad : new String[] {"{ not json", "", "[]", "\"text\"", "{\"texture\": 5}",
                "{\"texture\": {\"blur\": \"yes\", \"clamp\": [1]}}", "{\"texture\": null}"}) {
            Files.writeString(shaders.resolve("tex.png.mcmeta"), bad);
            assertDefaults(filtering(pack.readTexture(shaders, "tex.png")));
        }
    }

    @Test
    void aBadMcMetaBesideARawTextureKeepsTheRawDefaults(@TempDir Path shaders) throws IOException {
        // raw textures default to blur and clamp
        Files.writeString(shaders.resolve("lut.mcmeta"), "{ not json");
        TextureFilteringData data = ShaderPack.readMcMetaFiltering(shaders.resolve("lut.mcmeta"), "lut.mcmeta", true, true);
        assertTrue(data.shouldBlur());
        assertTrue(data.shouldClamp());
        Files.writeString(shaders.resolve("lut.mcmeta"), "{\"texture\": []}");
        data = ShaderPack.readMcMetaFiltering(shaders.resolve("lut.mcmeta"), "lut.mcmeta", true, true);
        assertTrue(data.shouldBlur());
        assertTrue(data.shouldClamp());
    }

    // A document whose deepest point sits inside `depth` open containers, while
    // still carrying a working top-level "texture" object.
    private static String nestedToDepth(int depth) {
        StringBuilder sb = new StringBuilder("{\"texture\":{\"blur\":true,\"clamp\":true},\"x\":");
        for (int i = 1; i < depth; i++) {
            sb.append("{\"x\":");
        }
        sb.append("1");
        for (int i = 1; i < depth; i++) {
            sb.append("}");
        }
        return sb.append("}").toString();
    }

    @Test
    void anOversizedMcMetaIsIgnoredAndTheTextureStillLoads(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        Files.write(shaders.resolve("tex.png"), new byte[] {1, 2, 3});
        // A valid document padded past the byte cap: without the cap this parses and
        // applies, so default filtering proves the cap rejected it before parse.
        byte[] big = new byte[ShaderPack.MAX_MCMETA_BYTES + 1];
        Arrays.fill(big, (byte) ' ');
        byte[] head = "{\"texture\":{\"blur\":true,\"clamp\":true}}".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(head, 0, big, 0, head.length);
        Files.write(shaders.resolve("tex.png.mcmeta"), big);
        assertDefaults(filtering(pack.readTexture(shaders, "tex.png")));
    }

    @Test
    void anOverDeepMcMetaIsIgnoredButMaxDepthApplies(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        Files.write(shaders.resolve("tex.png"), new byte[] {1, 2, 3});
        // Both documents are valid JSON Gson would happily parse: defaults at the
        // over-deep one prove the streaming depth guard rejected it, while the
        // boundary one must still take effect.
        Files.writeString(shaders.resolve("tex.png.mcmeta"), nestedToDepth(ShaderPack.MAX_MCMETA_DEPTH + 1));
        assertDefaults(filtering(pack.readTexture(shaders, "tex.png")));
        Files.writeString(shaders.resolve("tex.png.mcmeta"), nestedToDepth(ShaderPack.MAX_MCMETA_DEPTH));
        TextureFilteringData data = filtering(pack.readTexture(shaders, "tex.png"));
        assertTrue(data.shouldBlur());
        assertTrue(data.shouldClamp());
    }

    @Test
    void anUppercaseMcMetaSidecarAppliesAndLowercaseWins(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        Files.write(shaders.resolve("tex.png"), new byte[] {1, 2, 3});
        // Windows-authored spelling only: filtering must not be silently lost.
        Files.writeString(shaders.resolve("tex.png.MCMETA"), "{\"texture\": {\"blur\": true, \"clamp\": true}}");
        TextureFilteringData data = filtering(pack.readTexture(shaders, "tex.png"));
        assertTrue(data.shouldBlur());
        assertTrue(data.shouldClamp());
        // Both spellings ship: canonical lowercase wins.
        Files.writeString(shaders.resolve("tex.png.mcmeta"), "{\"texture\": {\"blur\": false, \"clamp\": true}}");
        data = filtering(pack.readTexture(shaders, "tex.png"));
        assertFalse(data.shouldBlur());
        assertTrue(data.shouldClamp());
        // Present but unreadable lowercase does not fall through to uppercase.
        Files.writeString(shaders.resolve("tex.png.mcmeta"), "{ not json");
        assertDefaults(filtering(pack.readTexture(shaders, "tex.png")));
        // Raw-texture helper site shares the fallback.
        Files.writeString(shaders.resolve("lut.MCMETA"), "{\"texture\": {\"blur\": false, \"clamp\": false}}");
        data = ShaderPack.readMcMetaFiltering(shaders.resolve("lut.mcmeta"), "lut.mcmeta", true, true);
        assertFalse(data.shouldBlur());
        assertFalse(data.shouldClamp());
    }

    @Test
    void aValidMcMetaStillApplies(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        Files.write(shaders.resolve("tex.png"), new byte[] {1, 2, 3});
        Files.writeString(shaders.resolve("tex.png.mcmeta"), "{\"texture\": {\"blur\": true, \"clamp\": true}}");
        TextureFilteringData data = filtering(pack.readTexture(shaders, "tex.png"));
        assertTrue(data.shouldBlur());
        assertTrue(data.shouldClamp());
        // one good key beside one bad key keeps the good one
        Files.writeString(shaders.resolve("tex.png.mcmeta"), "{\"texture\": {\"blur\": true, \"clamp\": \"no\"}}");
        data = filtering(pack.readTexture(shaders, "tex.png"));
        assertTrue(data.shouldBlur());
        assertFalse(data.shouldClamp());
        // no mcmeta at all: defaults
        Files.delete(shaders.resolve("tex.png.mcmeta"));
        assertDefaults(filtering(pack.readTexture(shaders, "tex.png")));
        assertEquals(true, ShaderPack.readMcMetaFiltering(shaders.resolve("none.mcmeta"), "none", true, true).shouldBlur());
    }
}
