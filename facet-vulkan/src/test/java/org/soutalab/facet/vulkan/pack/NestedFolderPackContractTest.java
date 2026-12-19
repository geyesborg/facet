package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A double-nested folder pack ({@code MyPack/MyPack/shaders}) is listed as
 * valid by the directory manager's walk, so activation must resolve the
 * nested {@code shaders/} root the same way the zip form does. A top-level
 * {@code shaders/} still wins by depth, and a folder with no {@code shaders}
 * directory anywhere resolves to nothing.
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
}
