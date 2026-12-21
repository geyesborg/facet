package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
