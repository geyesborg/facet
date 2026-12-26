package org.soutalab.facet.shader.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code ShaderpackDirectoryManager} walked its directory listings with
 * stream pipelines: a filter/map/collect for {@code enumerate}, two
 * filter/collect passes for the folder copy, and a filter/anyMatch for
 * each validity probe. Plain iterator loops now fill the same list, the
 * same {@code HashSet} and short-circuit on the same first match, so
 * which packs list, in which order, which count as valid and what the
 * copy leaves behind must be exactly what the stream version produced.
 */
class ShaderpackDirectoryManagerLoopContractTest {

    @TempDir
    Path tempDir;

    @Test
    void enumerateListsOnlyValidPacksInSortedOrder() throws IOException {
        folderPack("beta");
        folderPack("Alpha");
        Files.createDirectories(tempDir.resolve("not-a-pack"));
        Files.writeString(tempDir.resolve("notes.txt"), "hi");
        zipPack("gamma.zip", "shaders/");
        zipPack("empty.zip", "readme.txt");

        assertEquals(List.of("Alpha", "beta", "gamma.zip"),
                new ArrayList<>(new ShaderpackDirectoryManager(tempDir).enumerate()));
    }

    @Test
    void folderValidityNeedsNestedShadersDirectory() throws IOException {
        ShaderpackDirectoryManager manager = new ShaderpackDirectoryManager(tempDir);
        Path nested = folderPack("nested");
        Path upper = tempDir.resolve("upper");
        Files.createDirectories(upper.resolve("SHADERS"));
        Path namedShaders = tempDir.resolve("shaders");
        Files.createDirectories(namedShaders);
        Path fileOnly = tempDir.resolve("file-only");
        Files.createDirectories(fileOnly);
        Files.writeString(fileOnly.resolve("shaders"), "not a directory");

        assertTrue(manager.isValidShaderpack(nested));
        assertTrue(manager.isValidShaderpack(upper));
        assertFalse(manager.isValidShaderpack(namedShaders));
        assertFalse(manager.isValidShaderpack(fileOnly));
        assertFalse(manager.isValidShaderpack(tempDir));
    }

    @Test
    void zipValidityNeedsShadersDirectoryInside() throws IOException {
        ShaderpackDirectoryManager manager = new ShaderpackDirectoryManager(tempDir);
        zipPack("with.zip", "shaders/composite.fsh");
        zipPack("without.zip", "other/composite.fsh");
        Files.writeString(tempDir.resolve("corrupt.zip"), "not a zip");

        assertTrue(manager.isValidShaderpack(tempDir.resolve("with.zip")));
        assertFalse(manager.isValidShaderpack(tempDir.resolve("without.zip")));
        assertFalse(manager.isValidShaderpack(tempDir.resolve("corrupt.zip")));
    }

    @Test
    void copyPackIntoDirectoryCopiesWholeFolderTree() throws IOException {
        Path source = tempDir.resolve("source-pack");
        Files.createDirectories(source.resolve("pack-shaders/lib"));
        Files.createDirectories(source.resolve("empty-dir-xyz"));
        Files.writeString(source.resolve("pack-shaders/composite.fsh"), "composite");
        Files.writeString(source.resolve("pack-shaders/lib/common.glsl"), "common");
        Files.writeString(source.resolve("readme.txt"), "readme");
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));

        new ShaderpackDirectoryManager(root).copyPackIntoDirectory("copied", source);

        Path target = root.resolve("copied");
        assertTrue(Files.isDirectory(target.resolve("pack-shaders/lib")));
        assertTrue(Files.isDirectory(target.resolve("empty-dir-xyz")));
        assertEquals("composite", Files.readString(target.resolve("pack-shaders/composite.fsh")));
        assertEquals("common", Files.readString(target.resolve("pack-shaders/lib/common.glsl")));
        assertEquals("readme", Files.readString(target.resolve("readme.txt")));
    }

    private Path folderPack(String name) throws IOException {
        Path pack = tempDir.resolve(name);
        Files.createDirectories(pack.resolve("shaders"));
        return pack;
    }

    private void zipPack(String name, String entry) throws IOException {
        try (OutputStream out = Files.newOutputStream(tempDir.resolve(name));
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(entry));
            if (!entry.endsWith("/")) {
                zip.write("x".getBytes(StandardCharsets.UTF_8));
            }
            zip.closeEntry();
        }
    }
}
