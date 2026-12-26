package org.soutalab.facet.shader.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Stripping section-sign formatting from a pack name for the
 * {@code enumerate} sort key copied the whole name with
 * {@code toCharArray} before walking it once into the cleaned array.
 * The name is now scanned in place with {@code charAt}; a section sign
 * still skips the character after it (including another section sign,
 * a space, or nothing at the end), so the stripped keys and the listed
 * order are unchanged.
 */
class ShaderpackRemoveFormattingInPlaceScanContractTest {

    @TempDir
    Path tempDir;

    @Test
    void formattedNamesSortByInPlaceStrippedKey() throws IOException {
        folderPack("§§Zulu");
        folderPack("§aAlpha");
        folderPack("Beta§");
        folderPack("§l§oGamma");
        folderPack("delta");
        folderPack("§");

        assertEquals(List.of(
                "§",
                "§aAlpha",
                "Beta§",
                "delta",
                "§l§oGamma",
                "§§Zulu"),
                new ArrayList<>(new ShaderpackDirectoryManager(tempDir).enumerate()));
    }

    @Test
    void sectionSignSkipsWhateverFollowsIt() throws IOException {
        folderPack("E§fF");
        folderPack("A§§B");
        folderPack("C§ D");

        assertEquals(List.of("A§§B", "C§ D", "E§fF"),
                new ArrayList<>(new ShaderpackDirectoryManager(tempDir).enumerate()));
    }

    @Test
    void plainNamesStillSortUnchanged() throws IOException {
        folderPack("zebra");
        folderPack("Apple");
        folderPack("mango");

        assertEquals(List.of("Apple", "mango", "zebra"),
                new ArrayList<>(new ShaderpackDirectoryManager(tempDir).enumerate()));
    }

    private void folderPack(String name) throws IOException {
        Files.createDirectories(tempDir.resolve(name).resolve("shaders"));
    }
}
