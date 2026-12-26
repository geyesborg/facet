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
 * The {@code .zip} suffix test folded the last four characters instead
 * of lowercasing a copy of the whole path for every file in the pack
 * list. The extension is a fixed ASCII spelling recognised in any
 * ASCII case, and nothing else may start or stop matching: a dotted
 * capital I in the extension never matched the old ROOT-lowercase
 * test (it expands to two characters), and a name that merely ends
 * in the letters without the dot stays invalid.
 */
class ShaderpackZipExtensionContractTest {

    @TempDir
    Path tempDir;

    @Test
    void asciiCaseZipExtensionsStillValid() throws IOException {
        for (String name : new String[] {
                "Lower.zip", "Upper.ZIP", "Mixed.Zip", "Tail.ziP", ".zip"}) {
            Path zip = writeZip(name, "shaders/composite.fsh");
            assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip), name);
        }
    }

    @Test
    void nonZipSuffixesStayInvalid() throws IOException {
        for (String name : new String[] {
                "Pack.zipx", "Pack.zIp.bak", "zip", "Pack.zi", "notes.txt"}) {
            Path zip = writeZip(name, "shaders/composite.fsh");
            assertFalse(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip), name);
        }
    }

    @Test
    void unicodeFoldExtensionStaysInvalid() throws IOException {
        Path zip = writeZip("Fold.z\u0130p", "shaders/composite.fsh");
        assertFalse(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip));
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
