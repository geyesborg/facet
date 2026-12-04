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
