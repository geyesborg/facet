package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.discovery.ShaderpackDirectoryManager;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderPackFilesTest {
    @TempDir
    Path temp;

    @Test
    void importsZipIntoNewFolderAndMakesItDiscoverable() throws IOException {
        Path source = zip(temp.resolve("Pack.zip"), "pack/shaders/composite.fsh");
        Path root = temp.resolve("shaderpacks");

        assertTrue(ShaderPackFiles.importZip(root, source));
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(root.resolve("Pack.zip")));
        assertEquals(List.of("Pack.zip"), new ShaderpackDirectoryManager(root).enumerate());
    }

    @Test
    void anUppercaseZipExtensionIsListedAndImportable() throws IOException {
        // A pack named MyPack.ZIP used to be invisible to the list and rejected by the drop import,
        // both of which tested the suffix case-sensitively.
        Path root = Files.createDirectory(temp.resolve("shaderpacks"));
        zip(root.resolve("Upper.ZIP"), "pack/shaders/composite.fsh");
        zip(root.resolve("Mixed.Zip"), "shaders/composite.fsh");
        zip(root.resolve("Plain.zip"), "shaders/composite.fsh");
        zip(root.resolve("NotAPack.ZIP"), "assets/minecraft/textures/texture.png");
        assertEquals(List.of("Mixed.Zip", "Plain.zip", "Upper.ZIP"),
                new ShaderpackDirectoryManager(root).enumerate().stream().sorted().toList());

        Path source = zip(temp.resolve("Dropped.ZIP"), "pack/shaders/composite.fsh");
        Path target = temp.resolve("imports");
        assertTrue(ShaderPackFiles.importZip(target, source));
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(target.resolve("Dropped.ZIP")));
        assertEquals(List.of("Dropped.ZIP"), new ShaderpackDirectoryManager(target).enumerate());

        // a non-zip extension is still refused
        Path text = temp.resolve("Pack.txt");
        Files.copy(source, text);
        assertFalse(ShaderPackFiles.importZip(target, text));
    }

    @Test
    void refusesNonPacksAndLeavesExistingFilesInPlace() throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaderpacks"));
        Path existing = zip(root.resolve("Pack.zip"), "shaders/gbuffers_terrain.fsh");
        byte[] original = Files.readAllBytes(existing);
        Path duplicate = zip(temp.resolve("Pack.zip"), "shaders/composite.fsh");
        Path invalid = zip(temp.resolve("Resource.zip"), "assets/minecraft/textures/texture.png");

        assertFalse(ShaderPackFiles.importZip(root, invalid));
        assertFalse(ShaderPackFiles.importZip(root, temp));
        assertThrows(FileAlreadyExistsException.class, () -> ShaderPackFiles.importZip(root, duplicate));
        assertArrayEquals(original, Files.readAllBytes(existing));
        try (var files = Files.list(root)) {
            assertEquals(List.of(existing), files.toList());
        }
    }

    private static Path zip(Path path, String entry) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry(entry));
            out.closeEntry();
        }
        return path;
    }
}
