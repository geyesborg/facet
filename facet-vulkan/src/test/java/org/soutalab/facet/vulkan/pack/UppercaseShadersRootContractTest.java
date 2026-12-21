package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.discovery.ShaderpackDirectoryManager;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Windows-authored pack shipping {@code SHADERS/} instead of
 * {@code shaders/} was hidden from the pack list and could not resolve a
 * root on activation, in a zip or on a case-sensitive filesystem. The root
 * folder name is now recognised in any case in both seats; an exact
 * lowercase {@code shaders} at the same depth still wins, and a shallower
 * root still beats a deeper one.
 */
class UppercaseShadersRootContractTest {

    @TempDir
    Path tempDir;

    @Test
    void uppercaseFolderPackIsListedAndResolves() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path upper = Files.createDirectories(pack.resolve("SHADERS"));
        Files.writeString(upper.resolve("composite.fsh"), "#version 120\n");

        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(pack));
        assertEquals(upper, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void uppercaseZipPackIsListedAndResolves() throws IOException {
        Path zip = writeZip("MyPack.zip", "SHADERS/composite.fsh");

        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip));
        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                UppercaseShadersRootContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("SHADERS"), ShaderPackRuntime.findShadersRoot(root));
        }
    }

    @Test
    void lowercaseWinsBothShipInZip() throws IOException {
        Path zip = writeZip("MyPack.zip",
                "SHADERS/composite.fsh", "shaders/composite.fsh");

        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                UppercaseShadersRootContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("shaders"), ShaderPackRuntime.findShadersRoot(root));
        }
    }

    @Test
    void shallowerUppercaseBeatsDeeperLowercase() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path upper = Files.createDirectories(pack.resolve("SHADERS"));
        Files.createDirectories(pack.resolve("MyPack").resolve("shaders"));

        assertEquals(upper, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void nestedUppercaseResolvesAndMissingStaysInvalid() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path nested = Files.createDirectories(pack.resolve("MyPack").resolve("Shaders"));

        assertEquals(nested, ShaderPackRuntime.findShadersRoot(pack));

        Path empty = Files.createDirectories(tempDir.resolve("Empty").resolve("lib"));
        assertFalse(new ShaderpackDirectoryManager(tempDir)
                .isValidShaderpack(empty.getParent()));
        assertNull(ShaderPackRuntime.findShadersRoot(empty.getParent()));
    }

    private Path writeZip(String name, String... entries) throws IOException {
        Path zip = tempDir.resolve(name);
        try (OutputStream out = Files.newOutputStream(zip);
                ZipOutputStream zipOut = new ZipOutputStream(out)) {
            for (String entry : entries) {
                zipOut.putNextEntry(new ZipEntry(entry));
                zipOut.write("#version 120\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zipOut.closeEntry();
            }
        }
        return zip;
    }
}
