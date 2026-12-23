package org.soutalab.facet.shader.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code shaders} folder is a fixed ASCII spelling recognised in any
 * ASCII case ({@code SHADERS/} packs list), but the match used
 * {@code equalsIgnoreCase}, which also folds Unicode case: a long-s
 * folder spelling counted as a valid shaderpack instead of staying
 * invalid like any other mistyped folder name.
 */
class ShaderpackShadersUnicodeCaseFoldContractTest {

    @TempDir
    Path tempDir;

    @Test
    void unicodeFoldFolderPackStaysInvalid() throws IOException {
        Path foldPack = tempDir.resolve("FoldPack");
        Files.createDirectories(foldPack.resolve("\u017fhaders"));
        assertFalse(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(foldPack));

        Path foldTailPack = tempDir.resolve("FoldTailPack");
        Files.createDirectories(foldTailPack.resolve("shader\u017f"));
        assertFalse(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(foldTailPack));
    }

    @Test
    void unicodeFoldZipPackStaysInvalid() throws IOException {
        Path zip = writeZip("FoldPack.zip", "\u017fhaders/composite.fsh");
        assertFalse(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip));
    }

    @Test
    void asciiCaseFolderPackStillValid() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Files.createDirectories(pack.resolve("SHADERS"));
        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(pack));

        Path zip = writeZip("MyPack.zip", "Shaders/composite.fsh");
        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip));
    }

    private Path writeZip(String name, String... entries) throws IOException {
        Path zip = tempDir.resolve(name);
        try (OutputStream out = Files.newOutputStream(zip);
                ZipOutputStream zipOut = new ZipOutputStream(out)) {
            for (String entry : entries) {
                zipOut.putNextEntry(new ZipEntry(entry));
                zipOut.write("#version 120\n".getBytes(StandardCharsets.UTF_8));
                zipOut.closeEntry();
            }
        }
        return zip;
    }
}
