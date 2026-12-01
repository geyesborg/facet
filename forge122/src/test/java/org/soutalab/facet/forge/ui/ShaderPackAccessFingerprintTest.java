package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The compile-failure retry fingerprint's coverage (T1-5g seat, BH13-2): the
 * fingerprint is the only trigger that retries a COMPILE_FAILED pack, so it
 * must move when the pack's shader sources change on disk - including the
 * dimension programs under {@code shaders/world0/} and the includes under
 * {@code lib/}, which the original direct-children-only walk never enumerated.
 * An in-place edit of such a file changes neither its parent directory's size
 * nor its mtime, so only the recursive walk sees it.
 */
class ShaderPackAccessFingerprintTest {

    private static void writePack(Path root) throws IOException {
        Path shaders = root.resolve("TestPack").resolve("shaders");
        Files.createDirectories(shaders.resolve("world0"));
        Files.createDirectories(shaders.resolve("lib"));
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), "void main() {}\n");
        Files.writeString(shaders.resolve("world0").resolve("gbuffers_terrain.vsh"),
                "void main() { int a; }\n");
        Files.writeString(shaders.resolve("lib").resolve("common.glsl"), "// lib v1\n");
    }

    @Test
    void fingerprintIsStableWhileNothingChanges(@TempDir Path root) throws IOException {
        writePack(root);
        String first = ShaderPackAccess.packFingerprint(root, "TestPack");
        assertNotNull(first);
        assertEquals(first, ShaderPackAccess.packFingerprint(root, "TestPack"),
                "an unchanged pack must never trigger a retry");
    }

    @Test
    void inPlaceEditInsideADimensionSubdirectoryMovesTheFingerprint(@TempDir Path root)
            throws IOException {
        writePack(root);
        String before = ShaderPackAccess.packFingerprint(root, "TestPack");
        // The common fix pattern after a compile failure: edit the dimension
        // program in place, inside shaders/world0/.
        Files.writeString(root.resolve("TestPack/shaders/world0/gbuffers_terrain.vsh"),
                "void main() { int fixed; }\n");
        assertNotEquals(before, ShaderPackAccess.packFingerprint(root, "TestPack"),
                "an edit inside shaders/world0/ must move the fingerprint (BH13-2)");
    }

    @Test
    void sameSizeEditWithANewerMtimeMovesTheFingerprint(@TempDir Path root) throws IOException {
        writePack(root);
        Path lib = root.resolve("TestPack/shaders/lib/common.glsl");
        String before = ShaderPackAccess.packFingerprint(root, "TestPack");
        Files.writeString(lib, "// lib v2\n");
        Files.setLastModifiedTime(lib, FileTime.fromMillis(
                Files.getLastModifiedTime(lib).toMillis() + 60_000L));
        assertNotEquals(before, ShaderPackAccess.packFingerprint(root, "TestPack"),
                "a same-size edit is carried by the file's mtime - the walk must read it");
    }

    @Test
    void directChildEditStillMovesTheFingerprint(@TempDir Path root) throws IOException {
        writePack(root);
        String before = ShaderPackAccess.packFingerprint(root, "TestPack");
        Files.writeString(root.resolve("TestPack/shaders/gbuffers_terrain.vsh"),
                "void main() { int changed; }\n");
        assertNotEquals(before, ShaderPackAccess.packFingerprint(root, "TestPack"),
                "the pre-BH13-2 coverage (direct children) must not regress");
    }

    @Test
    void unreadablePackYieldsNoFingerprint(@TempDir Path root) {
        assertNull(ShaderPackAccess.packFingerprint(root, "NoSuchPack"),
                "an unreadable pack must never trigger a retry");
    }
}
