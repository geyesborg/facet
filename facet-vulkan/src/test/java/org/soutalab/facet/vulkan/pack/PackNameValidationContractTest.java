package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The configured pack name is a single name from the shaderpacks folder, not a
 * path: a hand-edited config carrying {@code ../}, an absolute path, or a NUL
 * must land in the compile-failed state instead of activating a pack outside
 * the managed folder or throwing {@code InvalidPathException} out of
 * {@code activate}. Ordinary single-segment names keep their existing
 * behaviour.
 */
class PackNameValidationContractTest {

    private static void makePack(Path root, String name) throws IOException {
        Path shaders = root.resolve(name).resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), "void main() {}\n");
    }

    @Test
    void traversalAndAbsoluteNamesAreRefusedNotActivated(@TempDir Path tempDir) throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));
        // A real, valid pack outside the managed folder: reachable only by
        // escaping the root, which is exactly what must not happen.
        makePack(tempDir, "Outside");
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);

        assertFalse(runtime.isPackValid("../Outside"));
        assertFalse(runtime.activate("../Outside"));
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
        assertFalse(runtime.packActive());

        assertFalse(runtime.activate(tempDir.resolve("Outside").toString()));
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
        assertFalse(runtime.packActive());
    }

    @Test
    void malformedNamesFailClosedInsteadOfThrowing(@TempDir Path root) {
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);

        for (String name : new String[] {
                "bad\0name", "", ".", "..", "a/b", "a\\b", "/abs", "\\abs"}) {
            assertFalse(runtime.isPackValid(name), name);
            assertFalse(runtime.activate(name), name);
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state(), name);
            assertFalse(runtime.packActive(), name);
        }
        assertFalse(runtime.isPackValid(null));
        assertFalse(runtime.activate(null));
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
    }

    @Test
    void symlinkedPackEscapingTheRootIsRefused(@TempDir Path tempDir) throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));
        makePack(tempDir, "Outside");
        try {
            Files.createSymbolicLink(root.resolve("Escape"), tempDir.resolve("Outside"));
        } catch (UnsupportedOperationException | IOException e) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links unavailable: " + e);
        }
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);

        assertFalse(runtime.isPackValid("Escape"));
        assertFalse(runtime.activate("Escape"));
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
        assertFalse(runtime.packActive());
    }

    @Test
    void ordinarySingleSegmentNamesAreUnchanged(@TempDir Path root) throws IOException {
        makePack(root, "Alpha");
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);

        assertTrue(runtime.isPackValid("Alpha"));
        assertFalse(runtime.isPackValid("Missing"));
        // A missing ordinary name keeps the existing compile-failed path.
        assertFalse(runtime.activate("Missing"));
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
        assertFalse(runtime.packActive());
    }
}
