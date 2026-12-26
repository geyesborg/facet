package org.soutalab.facet.shader.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code enumerate} sorts pack names with section-sign formatting
 * stripped. The stripping used to run inside the comparator, so every
 * comparison re-stripped both names (two char arrays and a string
 * each) instead of stripping each name once. The stripped keys, the
 * case-insensitive-then-natural comparison and the stable tie order
 * are unchanged, so the listed order must be exactly what the
 * comparator version produced.
 */
class ShaderpackEnumerateFormattingKeyContractTest {

    @TempDir
    Path tempDir;

    @Test
    void formattedAndPlainNamesSortByStrippedKey() throws IOException {
        folderPack("\u00a7");
        folderPack("\u00a7lAlpha");
        folderPack("alpha");
        folderPack("\u00a7aBeta");
        folderPack("delta");
        folderPack("\u00a7rDelta2");
        zipPack("epsilon.ZIP");
        folderPack("Gamma\u00a7");

        Collection<String> names = new ShaderpackDirectoryManager(tempDir).enumerate();

        assertEquals(List.of(
                "\u00a7",
                "\u00a7lAlpha",
                "alpha",
                "\u00a7aBeta",
                "delta",
                "\u00a7rDelta2",
                "epsilon.ZIP",
                "Gamma\u00a7"), new ArrayList<>(names));
    }

    @Test
    void invalidEntriesStayExcludedAndResultStaysMutable() throws IOException {
        folderPack("ValidPack");
        Files.createDirectories(tempDir.resolve("NoShadersFolder"));
        Files.writeString(tempDir.resolve("plain.txt"), "not a pack");

        Collection<String> names = new ShaderpackDirectoryManager(tempDir).enumerate();

        assertEquals(List.of("ValidPack"), new ArrayList<>(names));
        names.add("caller-owned");
        assertTrue(names.contains("caller-owned"));
    }

    @Test
    void emptyDirectoryEnumeratesEmpty() throws IOException {
        assertTrue(new ShaderpackDirectoryManager(tempDir).enumerate().isEmpty());
    }

    private void folderPack(String name) throws IOException {
        Files.createDirectories(tempDir.resolve(name).resolve("shaders"));
    }

    private void zipPack(String name) throws IOException {
        try (OutputStream out = Files.newOutputStream(tempDir.resolve(name));
                ZipOutputStream zipOut = new ZipOutputStream(out)) {
            zipOut.putNextEntry(new ZipEntry("shaders/composite.fsh"));
            zipOut.write("#version 120\n".getBytes(StandardCharsets.UTF_8));
            zipOut.closeEntry();
        }
    }
}
