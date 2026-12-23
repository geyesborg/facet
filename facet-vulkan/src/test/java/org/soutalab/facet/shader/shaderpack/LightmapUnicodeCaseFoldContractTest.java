package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vanilla-lightmap resource location is a fixed ASCII spelling
 * recognised in any ASCII case ({@code Minecraft:Dynamic/Lightmap_1}
 * answers with the marker). Matching it with {@code equalsIgnoreCase}
 * also folded Unicode case, so a dotless-i spelling answered with the
 * lightmap marker instead of resolving as an ordinary resource
 * location like any other mistyped location.
 */
class LightmapUnicodeCaseFoldContractTest {

    private static ShaderPack pack(Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"),
                "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"),
                "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        return new ShaderPack(shaders, Map.of(), List.of());
    }

    @Test
    void foldSpellingsAreNotLightmapMarkers(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        for (String spelling : new String[]{
                "m\u0131necraft:dynamic/lightmap_1",
                "minecraft:dynam\u0131c/lightmap_1",
                "minecraft:dynamic/l\u0131ghtmap_1",
                "minecraft:dynamic/l\u0131ght_map_1"}) {
            CustomTextureData data = pack.readTexture(shaders, spelling);
            assertFalse(data instanceof CustomTextureData.LightmapMarker,
                    spelling + " is not the vanilla lightmap spelling");
        }
    }

    @Test
    void asciiSpellingsStillAnswerWithMarker(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        for (String spelling : new String[]{
                "minecraft:dynamic/lightmap_1",
                "Minecraft:Dynamic/Lightmap_1",
                "MINECRAFT:DYNAMIC/LIGHT_MAP_1"}) {
            CustomTextureData data = pack.readTexture(shaders, spelling);
            assertTrue(data instanceof CustomTextureData.LightmapMarker,
                    spelling + " must answer with the lightmap marker, got " + data);
        }
    }
}
