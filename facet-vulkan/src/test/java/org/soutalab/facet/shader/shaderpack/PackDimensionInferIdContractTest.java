package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A control-only or em-space-only dimension name is a custom dimension, not a
 * blank one: it must not claim the overworld numeric id (and with it the
 * {@code world0} legacy folder) through {@code String.isBlank}, which reads
 * Unicode whitespace and FS-GS-RS-US as blank. Only a null or ASCII-blank
 * name takes the overworld default.
 */
class PackDimensionInferIdContractTest {

    private static final String SIMPLE_VSH = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;

    private static final String SIMPLE_FSH = """
            #version 120
            void main() {
                gl_FragData[0] = vec4(1.0);
            }
            """;

    @Test
    void controlBlankNamesDoNotClaimTheWorld0Folder(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "world0");
        Files.writeString(shaders.resolve("dimension.properties"), """
                dimension.world0="Some Other Dimension"
                """, StandardCharsets.UTF_8);

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        // The mapped dimension and the vanilla/blank defaults still resolve.
        assertEquals("world0", pack.folderForDimension("Some Other Dimension"));
        assertEquals("world0", pack.folderForDimension("minecraft:overworld"));
        assertEquals("world0", pack.folderForDimension(""));
        assertEquals("world0", pack.folderForDimension(" \t"));

        // Control/em-space-only names are custom dimensions: world0 belongs
        // to another dimension here, so they render the base shaders instead
        // of claiming it through the overworld numeric id.
        assertNull(pack.folderForDimension("\u001c"));
        assertNull(pack.folderForDimension("\u001f"));
        assertNull(pack.folderForDimension("\u2003"));
        assertNull(pack.folderForDimension("legend"));
    }

    private static void writeProgram(Path shaders, String folder) throws IOException {
        Path dir = folder == null ? shaders : shaders.resolve(folder);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("final.fsh"), SIMPLE_FSH, StandardCharsets.UTF_8);
    }
}
