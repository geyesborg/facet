package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * readTexture walks a resource location's colons in place instead of
 * splitting it into an array whose parts past the location were allocated
 * only to be discarded. The walk must keep split(":")'s exact rulings,
 * including its dropping of trailing empty parts: "a:b:" is exactly two
 * parts, "a::b" has an empty location, extra parts past the location are
 * warned about and ignored, and a value with nothing but colons after the
 * first one ("minecraft:", "::") has no location part and falls back to a
 * plain pack path.
 */
class ShaderPackResourceLocationWalkContractTest {

    private static ShaderPack pack(Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"),
                "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"),
                "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        return new ShaderPack(shaders, Map.of(), List.of());
    }

    private static void assertResource(ShaderPack pack, Path shaders, String path,
                                       String namespace, String location) throws IOException {
        CustomTextureData data = pack.readTexture(shaders, path);
        assertTrue(data instanceof CustomTextureData.ResourceData,
                path + " must resolve as a resource location, got " + data);
        CustomTextureData.ResourceData resource = (CustomTextureData.ResourceData) data;
        assertEquals(namespace, resource.getNamespace(), path + " namespace");
        assertEquals(location, resource.getLocation(), path + " location");
    }

    @Test
    void namespaceAndLocationAreReadWithoutSplit(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        assertResource(pack, shaders, "otherpack:textures/foo", "otherpack", "textures/foo");
        // Trailing colon: split drops the empty part, still two parts.
        assertResource(pack, shaders, "otherpack:textures/foo:", "otherpack", "textures/foo");
        // Empty location between two colons is a real (empty) location.
        assertResource(pack, shaders, "otherpack::extra", "otherpack", "");
        // Empty namespace is kept as-is.
        assertResource(pack, shaders, ":textures/foo", "", "textures/foo");
    }

    @Test
    void partsPastTheLocationAreIgnored(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        assertResource(pack, shaders, "otherpack:textures/foo:extra", "otherpack", "textures/foo");
        // The lightmap ruling reads the location part only, extra part or not.
        CustomTextureData data = pack.readTexture(shaders, "minecraft:dynamic/lightmap_1:extra");
        assertTrue(data instanceof CustomTextureData.LightmapMarker,
                "lightmap with an extra part must still answer with the marker, got " + data);
    }

    @Test
    void colonOnlySuffixHasNoLocationAndFallsBackToPlainPath(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        // No location part: treated as a plain pack path, whose missing-file
        // read fails as an ordinary per-texture failure callers already skip
        // (IOException on Linux; on Windows the colon makes the plain path
        // itself invalid, InvalidPathException - never an indexing crash).
        for (String path : new String[] {"minecraft:", "::", "otherpack::"}) {
            Exception failure = assertThrows(Exception.class,
                    () -> pack.readTexture(shaders, path));
            assertFalse(failure instanceof ArrayIndexOutOfBoundsException,
                    path + " must not index past the walk: " + failure);
        }
    }

    @Test
    void plainPathWithoutColonStillReadsThePackFile(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        byte[] png = {1, 2, 3, 4};
        Files.write(shaders.resolve("plain.png"), png);
        CustomTextureData data = pack.readTexture(shaders, "plain.png");
        assertTrue(data instanceof CustomTextureData.PngData,
                "plain path must read the pack file, got " + data);
        assertArrayEquals(png, ((CustomTextureData.PngData) data).getContent());
    }
}
