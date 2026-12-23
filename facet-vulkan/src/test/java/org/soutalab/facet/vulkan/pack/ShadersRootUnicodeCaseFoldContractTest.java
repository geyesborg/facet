package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The {@code shaders} root folder is a fixed ASCII spelling recognised
 * in any ASCII case on activation ({@code SHADERS/} resolves as a
 * fallback below an exact same-depth {@code shaders}). Matching it
 * with {@code equalsIgnoreCase} also folded Unicode case, so a long-s
 * spelling of the folder resolved as the pack root instead of staying
 * unresolved like any other mistyped folder name - and a shallow fold
 * folder beat a deeper exact root.
 */
class ShadersRootUnicodeCaseFoldContractTest {

    @TempDir
    Path tempDir;

    @Test
    void foldFolderStaysUnresolved() throws IOException {
        Path pack = tempDir.resolve("FoldPack");
        Files.createDirectories(pack.resolve("\u017fhaders"));

        assertNull(ShaderPackRuntime.findShadersRoot(pack));

        Path tail = tempDir.resolve("FoldTailPack");
        Files.createDirectories(tail.resolve("shader\u017f"));

        assertNull(ShaderPackRuntime.findShadersRoot(tail));
    }

    @Test
    void foldZipFolderStaysUnresolved() throws IOException {
        Path zip = writeZip("FoldPack.zip", "\u017fhaders/composite.fsh");

        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                ShadersRootUnicodeCaseFoldContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertNull(ShaderPackRuntime.findShadersRoot(root));
        }
    }

    @Test
    void shallowFoldDoesNotBeatDeeperExactRoot() throws IOException {
        Path pack = tempDir.resolve("NestedPack");
        Files.createDirectories(pack.resolve("\u017fhaders"));
        Path exact = Files.createDirectories(
                pack.resolve("NestedPack").resolve("shaders"));

        assertEquals(exact, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void asciiSpellingsStillResolve() throws IOException {
        Path pack = tempDir.resolve("UpperPack");
        Path upper = Files.createDirectories(pack.resolve("SHADERS"));

        assertEquals(upper, ShaderPackRuntime.findShadersRoot(pack));

        Path zip = writeZip("MixedPack.zip", "Shaders/composite.fsh");
        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                ShadersRootUnicodeCaseFoldContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("Shaders"),
                    ShaderPackRuntime.findShadersRoot(root));
        }
    }

    private Path writeZip(String name, String... entries) throws IOException {
        Path zip = tempDir.resolve(name);
        try (OutputStream out = Files.newOutputStream(zip);
                ZipOutputStream zipOut = new ZipOutputStream(out)) {
            for (String entry : entries) {
                zipOut.putNextEntry(new ZipEntry(entry));
                zipOut.write("#version 120\n"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zipOut.closeEntry();
            }
        }
        return zip;
    }
}
