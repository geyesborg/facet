package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.discovery.ShaderpackDirectoryManager;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A double-nested folder pack ({@code MyPack/MyPack/shaders}) is listed as
 * valid by the directory manager, so activation must resolve the nested
 * {@code shaders/} root the same way the zip form does. A top-level
 * {@code shaders/} still wins by depth, and a folder with no {@code shaders}
 * directory anywhere resolves to nothing.
 *
 * <p>The search stays bounded by the answer's depth and a shared directory
 * budget: it used to walk the whole pack tree on every activation, so an
 * unreadable or huge sibling folder failed or stalled a pack whose
 * {@code shaders/} was fine. A top-level {@code shaders/} resolves without
 * touching siblings, and the nested search goes breadth-first, stopping at
 * the shallowest root, skipping unreadable sibling subtrees and preserving
 * deep nested roots within the budget. The zip form reaches the same search
 * through the archive root, so it is pinned here too.
 */
class NestedFolderPackContractTest {

    @TempDir
    Path tempDir;

    @Test
    void nestedFolderPackResolvesItsShadersRoot() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path nested = Files.createDirectories(pack.resolve("MyPack").resolve("shaders"));
        Files.writeString(nested.resolve("composite.fsh"), "#version 120\n");

        assertEquals(nested, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void topLevelShadersWinsOverDeeperOne() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path top = Files.createDirectories(pack.resolve("shaders"));
        Files.createDirectories(pack.resolve("MyPack").resolve("shaders"));

        assertEquals(top, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void folderWithoutShadersResolvesToNull() throws IOException {
        Path pack = Files.createDirectories(tempDir.resolve("MyPack").resolve("lib"));

        assertNull(ShaderPackRuntime.findShadersRoot(pack.getParent()));
    }

    @Test
    void topLevelShadersResolvesDespiteUnreadableSibling() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path top = Files.createDirectories(pack.resolve("shaders"));
        Path sibling = unreadableSibling(pack);
        try {
            assertEquals(top, ShaderPackRuntime.findShadersRoot(pack));
        } finally {
            restorePermissions(sibling);
        }
    }

    @Test
    void nestedShadersResolvesDespiteUnreadableSibling() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path nested = Files.createDirectories(pack.resolve("MyPack").resolve("shaders"));
        Path sibling = unreadableSibling(pack);
        try {
            assertEquals(nested, ShaderPackRuntime.findShadersRoot(pack));
        } finally {
            restorePermissions(sibling);
        }
    }

    @Test
    void shallowerRootWinsOverDeeperOneFoundEarlierByDepthFirstWalk() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Files.createDirectories(pack.resolve("a").resolve("b").resolve("shaders"));
        Path shallow = Files.createDirectories(pack.resolve("c").resolve("shaders"));

        assertEquals(shallow, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void deeplyNestedShadersRootResolvesAndAgreesWithDirectoryManager() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Path deep = Files.createDirectories(
                pack.resolve("backup").resolve("nested").resolve("shaders"));
        Files.writeString(deep.resolve("composite.fsh"), "#version 120\n");

        assertEquals(deep, ShaderPackRuntime.findShadersRoot(pack));
        ShaderpackDirectoryManager manager = new ShaderpackDirectoryManager(tempDir);
        assertTrue(manager.isValidShaderpack(pack),
                "the manager must agree with activation on a deep nested shaders root");
        assertTrue(manager.enumerate().contains("MyPack"),
                "a deeply nested root must be listed, not hidden from the pack screen");
    }

    @Test
    void fileNamedShadersAtTopDoesNotBlockNestedRoot() throws IOException {
        Path pack = tempDir.resolve("MyPack");
        Files.createDirectories(pack);
        Files.writeString(pack.resolve("shaders"), "not a directory\n");
        Path nested = Files.createDirectories(pack.resolve("MyPack").resolve("shaders"));

        assertEquals(nested, ShaderPackRuntime.findShadersRoot(pack));
    }

    @Test
    void zipTopLevelShadersResolvesFromArchiveRoot() throws IOException {
        Path zip = writeZip("MyPack.zip",
                "backup/deep/old.txt", "shaders/composite.fsh", "a/b/shaders/composite.fsh");

        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                NestedFolderPackContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("shaders"), ShaderPackRuntime.findShadersRoot(root));
        }
    }

    @Test
    void zipNestedShadersResolvesShallowestFromArchiveRoot() throws IOException {
        Path zip = writeZip("MyPack.zip",
                "a/b/shaders/composite.fsh", "MyPack/shaders/composite.fsh");

        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip));
        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                NestedFolderPackContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("MyPack").resolve("shaders"),
                    ShaderPackRuntime.findShadersRoot(root));
        }
    }

    @Test
    void deeplyNestedZipShadersRootAgreesWithDirectoryManager() throws IOException {
        Path zip = writeZip("Deep.zip", "backup/nested/shaders/composite.fsh");

        assertTrue(new ShaderpackDirectoryManager(tempDir).isValidShaderpack(zip),
                "a deep nested zip root must be valid exactly as activation resolves it");
        try (FileSystem zipSystem = FileSystems.newFileSystem(zip,
                NestedFolderPackContractTest.class.getClassLoader())) {
            Path root = zipSystem.getRootDirectories().iterator().next();
            assertEquals(root.resolve("backup").resolve("nested").resolve("shaders"),
                    ShaderPackRuntime.findShadersRoot(root));
        }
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

    /**
     * A sibling folder the search cannot list, or an aborted test where the
     * platform or user (Windows, root) does not enforce the permissions.
     */
    private static Path unreadableSibling(Path pack) throws IOException {
        Path sibling = Files.createDirectories(pack.resolve("backup"));
        Files.writeString(sibling.resolve("old.txt"), "old\n");
        try {
            Files.setPosixFilePermissions(sibling, Set.of());
        } catch (UnsupportedOperationException e) {
            Assumptions.abort("POSIX permissions not supported on this platform");
        }
        try (Stream<Path> children = Files.list(sibling)) {
            children.findFirst();
        } catch (IOException expected) {
            return sibling;
        }
        restorePermissions(sibling);
        Assumptions.abort("unreadable directory is still listable (root?)");
        return sibling;
    }

    private static void restorePermissions(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, Set.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE));
    }
}
