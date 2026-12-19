package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * shaders.properties and dimension.properties are read as ISO-8859-1 with no BOM handling, so a
 * UTF-8 signature became three characters glued to the first key: {@code clouds=off} on the first
 * line was silently ignored and a leading {@code #ifdef} stopped being a directive. A leading
 * EF BB BF is now skipped in the shared reader. Distinct from the shader-source BOM (#2369).
 */
class PropertiesFileBomContractTest {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private static void write(Path file, boolean bom, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[(bom ? 3 : 0) + body.length];
        if (bom) {
            System.arraycopy(BOM, 0, all, 0, 3);
        }
        System.arraycopy(body, 0, all, bom ? 3 : 0, body.length);
        Files.write(file, all);
    }

    @Test
    void theReaderSkipsAnLeadingBomOnly(@TempDir Path dir) throws IOException {
        write(dir.resolve("shaders.properties"), true, "clouds=off\n");
        assertEquals("clouds=off\n", ShaderPack.readProperties(dir, "shaders.properties"));
        write(dir.resolve("shaders.properties"), false, "clouds=off\n");
        assertEquals("clouds=off\n", ShaderPack.readProperties(dir, "shaders.properties"));
        // a BOM-like sequence later in the file, or a two-byte file, is left alone
        Files.write(dir.resolve("two.properties"), new byte[] {(byte) 0xEF, (byte) 0xBB});
        assertEquals(2, ShaderPack.readProperties(dir, "two.properties").length());
        write(dir.resolve("mid.properties"), false, "a=b\n");
        assertEquals("a=b\n", ShaderPack.readProperties(dir, "mid.properties"));
    }

    @Test
    void aBomFirstKeyOfDimensionPropertiesStillMaps(@TempDir Path dir) throws IOException {
        write(dir.resolve("dimension.properties"), true, "dimension.nether=-1\ndimension.end=1\n");
        Optional<Properties> props = ShaderPack.loadPropertiesFile(dir, "dimension.properties", List.of());
        assertTrue(props.isPresent());
        assertEquals("-1", props.get().getProperty("dimension.nether"), "the first key is not prefixed by the BOM");
        assertEquals("1", props.get().getProperty("dimension.end"));
        write(dir.resolve("dimension.properties"), false, "dimension.nether=-1\ndimension.end=1\n");
        Properties plain = ShaderPack.loadPropertiesFile(dir, "dimension.properties", List.of()).orElseThrow();
        assertEquals("-1", plain.getProperty("dimension.nether"), "no BOM is unchanged");
    }

    @Test
    void aBomFirstKeyOfShadersPropertiesStillApplies(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("gbuffers_basic.vsh"), "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(dir.resolve("gbuffers_basic.fsh"), "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        write(dir.resolve("shaders.properties"), true, "clouds=off\n");

        ShaderPack withBom = new ShaderPack(dir, Map.of(), List.of());
        assertEquals(CloudSetting.OFF, withBom.getShaderProperties().getCloudSetting());

        write(dir.resolve("shaders.properties"), false, "clouds=off\n");
        ShaderPack plain = new ShaderPack(dir, Map.of(), List.of());
        assertEquals(CloudSetting.OFF, plain.getShaderProperties().getCloudSetting());

        // a leading conditional is still a directive behind a BOM
        write(dir.resolve("shaders.properties"), true, "#if 1\nclouds=off\n#endif\n");
        ShaderPack conditional = new ShaderPack(dir, Map.of(), List.of());
        assertEquals(CloudSetting.OFF, conditional.getShaderProperties().getCloudSetting());
    }
}
