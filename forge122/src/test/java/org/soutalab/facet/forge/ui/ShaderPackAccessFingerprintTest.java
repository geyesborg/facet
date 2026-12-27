package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void uppercaseShadersRootIsFingerprintedAndRetriesOnEdit(@TempDir Path root)
            throws IOException {
        Path shaders = Files.createDirectories(
                root.resolve("UpperPack").resolve("SHADERS").resolve("world0"));
        Path program = shaders.resolve("composite.fsh");
        Files.writeString(program, "void main() {}\n");

        String snapshot = ShaderPackAccess.packFingerprint(root, "UpperPack");
        assertNotNull(snapshot, "a pack whose root is SHADERS/ must be fingerprinted");
        assertTrue(snapshot.contains("composite.fsh"),
                "the fingerprint includes the shader file under uppercase SHADERS/");
        assertEquals(snapshot, ShaderPackAccess.packFingerprint(root, "UpperPack"),
                "an unchanged SHADERS/ pack keeps its fingerprint");

        Files.writeString(program, "void main() { /* fixed */ }\n");
        Files.setLastModifiedTime(program, FileTime.fromMillis(
                Files.getLastModifiedTime(program).toMillis() + 60_000L));
        assertNotEquals(snapshot, ShaderPackAccess.packFingerprint(root, "UpperPack"),
                "rewriting a shader under uppercase SHADERS/ must move the fingerprint");
    }

    @Test
    void nestedShadersRootIsFingerprintedAndRetriesOnEdit(@TempDir Path root)
            throws IOException {
        Path shaders = Files.createDirectories(
                root.resolve("NestedPack").resolve("NestedPack").resolve("shaders"));
        Path program = shaders.resolve("gbuffers_terrain.vsh");
        Files.writeString(program, "void main() { int a; }\n");

        String snapshot = ShaderPackAccess.packFingerprint(root, "NestedPack");
        assertNotNull(snapshot, "a double-nested pack must be fingerprinted");
        assertTrue(snapshot.contains("gbuffers_terrain.vsh"),
                "the fingerprint includes the shader file under the nested shaders/");
        assertEquals(snapshot, ShaderPackAccess.packFingerprint(root, "NestedPack"),
                "an unchanged nested pack keeps its fingerprint");

        Files.writeString(program, "void main() { int b; }\n");
        Files.setLastModifiedTime(program, FileTime.fromMillis(
                Files.getLastModifiedTime(program).toMillis() + 60_000L));
        assertNotEquals(snapshot, ShaderPackAccess.packFingerprint(root, "NestedPack"),
                "rewriting a nested shader file must move the fingerprint");
    }

    @Test
    void malformedPackNamesReturnNoFingerprintWithoutResolvingPaths(@TempDir Path tempDir)
            throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));
        Path outsidePack = Files.createDirectories(tempDir.resolve("OutsidePack"));
        Path outsideShaders = Files.createDirectories(outsidePack.resolve("shaders"));
        Files.writeString(outsideShaders.resolve("composite.fsh"), "void main() {}\n");
        Path nestedShaders = Files.createDirectories(
                root.resolve("a").resolve("b").resolve("shaders"));
        Files.writeString(nestedShaders.resolve("composite.fsh"), "void main() {}\n");

        assertNull(ShaderPackAccess.packFingerprint(root, ".."),
                "a parent-directory name must be refused before resolution");
        assertNull(ShaderPackAccess.packFingerprint(root, "../OutsidePack"),
                "traversal outside the root must be refused before resolution");
        assertNull(ShaderPackAccess.packFingerprint(root, outsidePack.toString()),
                "an absolute path must be refused before resolution");
        assertNull(ShaderPackAccess.packFingerprint(root, "a/b"),
                "a separator must be refused before resolution");
        assertNull(ShaderPackAccess.packFingerprint(root, "a\\b"),
                "a backslash separator must be refused before resolution");
        assertNull(ShaderPackAccess.packFingerprint(root, "bad\0name"),
                "a NUL-bearing name must be refused instead of throwing");
    }

    @Test
    void deeplyNestedShadersRootIsFingerprintedAndRetriesOnEdit(@TempDir Path root)
            throws IOException {
        Path shaders = Files.createDirectories(
                root.resolve("DeepPack").resolve("backup").resolve("nested").resolve("shaders"));
        Path program = shaders.resolve("composite.fsh");
        Files.writeString(program, "void main() {}\n");

        String snapshot = ShaderPackAccess.packFingerprint(root, "DeepPack");
        assertNotNull(snapshot, "a deep nested pack must be fingerprinted like activation resolves it");
        assertTrue(snapshot.contains("composite.fsh"),
                "the fingerprint includes the shader file under the deep nested shaders/");
        assertEquals(snapshot, ShaderPackAccess.packFingerprint(root, "DeepPack"),
                "an unchanged deep nested pack keeps its fingerprint");

        Files.writeString(program, "void main() { /* fixed */ }\n");
        Files.setLastModifiedTime(program, FileTime.fromMillis(
                Files.getLastModifiedTime(program).toMillis() + 60_000L));
        assertNotEquals(snapshot, ShaderPackAccess.packFingerprint(root, "DeepPack"),
                "rewriting a deep nested shader must move the fingerprint");
    }

    @Test
    void symlinkedPackEscapingTheRootYieldsNoFingerprint(@TempDir Path tempDir)
            throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));
        Path outsidePack = Files.createDirectories(tempDir.resolve("OutsidePack"));
        Path outsideShaders = Files.createDirectories(outsidePack.resolve("shaders"));
        Files.writeString(outsideShaders.resolve("composite.fsh"), "void main() {}\n");
        try {
            Files.createSymbolicLink(root.resolve("Escape"), outsidePack);
        } catch (UnsupportedOperationException | IOException e) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links unavailable: " + e);
        }

        assertNull(ShaderPackAccess.packFingerprint(root, "Escape"),
                "a pack symlink leaving the shaderpacks root must not be fingerprinted");
    }

    @Test
    void symlinkedZipEscapingTheRootYieldsNoFingerprint(@TempDir Path tempDir)
            throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("shaderpacks"));
        Path outsideZip = tempDir.resolve("Outside.zip");
        try (OutputStream out = Files.newOutputStream(outsideZip);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("shaders/composite.fsh"));
            zip.write("void main() {}\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try {
            Files.createSymbolicLink(root.resolve("Escape.zip"), outsideZip);
        } catch (UnsupportedOperationException | IOException e) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links unavailable: " + e);
        }

        assertNull(ShaderPackAccess.packFingerprint(root, "Escape.zip"),
                "a zip symlink leaving the shaderpacks root must not be fingerprinted");
    }

    @Test
    void missingShadersRootFingerprintsOnlyTheEntry(@TempDir Path root)
            throws IOException {
        Path pack = Files.createDirectories(root.resolve("NoShaders"));
        Path nested = Files.createDirectories(pack.resolve("backup").resolve("nested"));
        Path note = nested.resolve("notes.txt");
        Files.writeString(note, "old\n");

        String snapshot = ShaderPackAccess.packFingerprint(root, "NoShaders");
        assertNotNull(snapshot,
                "a readable pack entry without a shaders root still fingerprints");
        assertTrue(snapshot.startsWith("NoShaders:"),
                "the pack entry itself contributes to the fingerprint");
        assertFalse(snapshot.contains("notes.txt"),
                "a pack with no shaders root contributes only its entry");
        assertEquals(snapshot, ShaderPackAccess.packFingerprint(root, "NoShaders"),
                "the missing-root fingerprint stays stable while nothing changes");

        Files.writeString(note, "new\n");
        Files.setLastModifiedTime(note, FileTime.fromMillis(
                Files.getLastModifiedTime(note).toMillis() + 60_000L));
        assertEquals(snapshot, ShaderPackAccess.packFingerprint(root, "NoShaders"),
                "editing outside any shaders root does not trigger a retry");
    }

    @Test
    void unreadablePackYieldsNoFingerprint(@TempDir Path root) {
        assertNull(ShaderPackAccess.packFingerprint(root, "NoSuchPack"),
                "an unreadable pack must never trigger a retry");
    }
}
