package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The fixed shaderpack properties files (shaders/dimension/block/item/entity) were resolved by
 * their exact lowercase name only, so a Windows-authored pack shipping {@code shaders.PROPERTIES}
 * or {@code block.PROPERTIES} inside a zip or on a case-sensitive file system silently lost its
 * options, dimension mappings and id maps. Both readers now fall back to the stem-exact
 * uppercase-extension spelling; the canonical lowercase spelling wins when both ship.
 */
class PropertiesUppercaseExtensionContractTest {


    /**
     * The stem/extension precedence test ships several case spellings of
     * one file side by side. On a case-insensitive filesystem (Windows)
     * the spellings are a single file and cannot coexist, so that test is
     * untestable there.
     */
    private static void requireCaseSensitiveFileSystem(Path dir) throws IOException {
        Path probe = Files.createFile(dir.resolve("caseprobe"));
        try {
            Assumptions.assumeTrue(!Files.exists(dir.resolve("CASEPROBE")),
                    "case-insensitive filesystem: case spellings cannot coexist");
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    @Test
    void uppercaseExtensionIsReadAndLowercaseWinsWhenBothShip(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("shaders.PROPERTIES"), "clouds=off\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=off\n", ShaderPack.readProperties(dir, "shaders.properties"));

        Files.writeString(dir.resolve("shaders.properties"), "clouds=on\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=on\n", ShaderPack.readProperties(dir, "shaders.properties"),
                "the canonical lowercase spelling wins when both ship");

        assertNull(ShaderPack.readProperties(dir, "dimension.properties"),
                "neither spelling present stays absent");
    }

    @Test
    void uppercaseStemIsReadAndExactStemOutranksExactExtension(@TempDir Path dir) throws IOException {
        requireCaseSensitiveFileSystem(dir);
        Files.writeString(dir.resolve("SHADERS.PROPERTIES"), "clouds=both\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=both\n", ShaderPack.readProperties(dir, "shaders.properties"));

        Files.writeString(dir.resolve("shaders.PROPERTIES"), "clouds=extension\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=extension\n", ShaderPack.readProperties(dir, "shaders.properties"),
                "an exact stem outranks the both-uppercase spelling");

        Files.writeString(dir.resolve("SHADERS.properties"), "clouds=stem\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=extension\n", ShaderPack.readProperties(dir, "shaders.properties"),
                "an exact stem outranks an exact extension");

        Files.writeString(dir.resolve("DIMENSION.properties"), "dimension.world0=0\n", StandardCharsets.ISO_8859_1);
        assertEquals("dimension.world0=0\n", ShaderPack.readProperties(dir, "dimension.properties"),
                "an uppercase stem alone is read");

        Files.writeString(dir.resolve("shaders.properties"), "clouds=exact\n", StandardCharsets.ISO_8859_1);
        assertEquals("clouds=exact\n", ShaderPack.readProperties(dir, "shaders.properties"),
                "the canonical lowercase spelling wins when all ship");
    }

    @Test
    void uppercaseStemBlockPropertiesStillMaps(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("BLOCK.properties"), "block.100=minecraft:stone\n", StandardCharsets.ISO_8859_1);

        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(dir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(dir, options, List.of(new StringPair("MC_VERSION", "11202")));
        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
    }

    @Test
    void uppercaseShadersPropertiesStillApplies(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("gbuffers_basic.vsh"), "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(dir.resolve("gbuffers_basic.fsh"), "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        Files.writeString(dir.resolve("shaders.PROPERTIES"), "clouds=off\n", StandardCharsets.ISO_8859_1);

        ShaderPack pack = new ShaderPack(dir, Map.of(), List.of());
        assertEquals(CloudSetting.OFF, pack.getShaderProperties().getCloudSetting());
    }

    @Test
    void uppercaseBlockPropertiesStillMaps(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("block.PROPERTIES"), "block.100=minecraft:stone\n", StandardCharsets.ISO_8859_1);

        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(dir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(dir, options, List.of(new StringPair("MC_VERSION", "11202")));
        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
    }
}
