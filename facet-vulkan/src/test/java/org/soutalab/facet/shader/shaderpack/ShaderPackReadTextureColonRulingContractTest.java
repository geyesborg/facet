package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Second-round seat 208: readTexture decided "has a location" and "more
 * than two parts" by testing every character after the first colon, so
 * an ordinary resource location paid a scalar walk over its whole
 * location text. The rulings now come from the second colon and the
 * last character, scanning only past the second colon when the value
 * ends in a colon. split(":")'s rulings are unchanged, including its
 * dropping of trailing empty parts.
 */
class ShaderPackReadTextureColonRulingContractTest {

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
    void ordinaryAndExtraPartLocationsResolve(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        // No second colon: the whole tail is the location.
        assertResource(pack, shaders, "otherpack:textures/block/stone.png",
                "otherpack", "textures/block/stone.png");
        // Second colon with a non-colon last character: extra part ignored.
        assertResource(pack, shaders, "otherpack:textures/foo:extra", "otherpack", "textures/foo");
        // Empty location between two colons is a real (empty) location.
        assertResource(pack, shaders, "otherpack::extra", "otherpack", "");
        // Empty namespace is kept as-is.
        assertResource(pack, shaders, ":textures/foo", "", "textures/foo");
    }

    @Test
    void trailingColonShapesKeepSplitRulings(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        // Trailing colon drops the empty part: still exactly two parts.
        assertResource(pack, shaders, "otherpack:textures/foo:", "otherpack", "textures/foo");
        // Extra part before a trailing colon is still an extra part.
        assertResource(pack, shaders, "otherpack:textures/foo:extra:", "otherpack", "textures/foo");
        // Empty location with only colons after it still has a location:
        // "a::b:" splits to three parts, the empty one included.
        assertResource(pack, shaders, "otherpack::extra:", "otherpack", "");
    }

    @Test
    void colonOnlySuffixHasNoLocation(@TempDir Path shaders) throws IOException {
        ShaderPack pack = pack(shaders);
        for (String path : new String[] {"minecraft:", "::", "otherpack::", ":"}) {
            Exception failure = assertThrows(Exception.class,
                    () -> pack.readTexture(shaders, path));
            assertFalse(failure instanceof ArrayIndexOutOfBoundsException,
                    path + " must not index past the ruling: " + failure);
        }
    }

    @Test
    void locationTextIsNotWalkedCharacterByCharacter() throws IOException {
        // Structural pin, labelled as such: the ruling shape is not
        // observable through the resolved location, only through the
        // scan. The walk must not return to testing every character
        // after the first colon.
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/shader/"
                        + "shaderpack/ShaderPack.java"))
                .replace("\r\n", "\n");
        int start = source.indexOf("public CustomTextureData readTexture(Path root, String path)");
        int end = source.indexOf("if (namespace != null)", start);
        assertTrue(start >= 0 && end > start, "readTexture ruling must exist");
        String ruling = source.substring(start, end);
        assertTrue(ruling.contains("secondColon < 0"),
                "the no-second-colon ruling must not scan the location");
        assertFalse(ruling.contains("for (int i = colon + 1;"),
                "no per-character walk over the location text");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
