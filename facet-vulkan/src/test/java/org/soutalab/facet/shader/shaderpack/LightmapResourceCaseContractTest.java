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
 * Resource locations are case-insensitive (the game normalises them to
 * lowercase), but the vanilla-lightmap spelling was exact-matched, so
 * {@code Minecraft:Dynamic/Lightmap_1} missed the lightmap marker and fell
 * to the resource bridge / 1x1 white fallback: every sample of the declared
 * lightmap read flat white. Any case of the two defined spellings must
 * answer with the marker; other locations keep their own resolution.
 */
class LightmapResourceCaseContractTest {

    private static ShaderPack pack(Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"),
                "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"),
                "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        return new ShaderPack(shaders, Map.of(), List.of());
    }

    @Test
    void lightmapSpellingIsRecognisedInAnyCase(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        for (String spelling : new String[]{
                "minecraft:dynamic/lightmap_1",
                "minecraft:dynamic/light_map_1",
                "Minecraft:dynamic/lightmap_1",
                "minecraft:Dynamic/Lightmap_1",
                "MINECRAFT:DYNAMIC/LIGHTMAP_1",
                "Minecraft:Dynamic/Light_Map_1"}) {
            CustomTextureData data = pack.readTexture(shaders, spelling);
            assertTrue(data instanceof CustomTextureData.LightmapMarker,
                    spelling + " must answer with the lightmap marker, got " + data);
        }
    }

    @Test
    void otherLocationsAreNotLightmapMarkers(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        for (String spelling : new String[]{
                "minecraft:dynamic/lightmap_2",
                "otherpack:dynamic/lightmap_1",
                "minecraft:textures/lightmap_1"}) {
            CustomTextureData data = pack.readTexture(shaders, spelling);
            assertFalse(data instanceof CustomTextureData.LightmapMarker,
                    spelling + " is not the vanilla lightmap spelling");
        }
    }
}
