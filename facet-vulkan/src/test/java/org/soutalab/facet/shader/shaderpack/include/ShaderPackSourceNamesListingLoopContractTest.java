package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;

/**
 * Perf seat 315 under #1822: {@code findPresentSources} built the
 * directory name set with a stream pipeline
 * ({@code Files.list(...).map(...).collect(Collectors.toSet())}) for
 * every enumerated pack directory at load. A plain iterator loop into a
 * {@code HashSet} replaces it; the set is only probed with
 * {@code contains}, so which candidates enumerate, in candidate order,
 * and which bad entries are skipped must be exactly as before.
 */
class ShaderPackSourceNamesListingLoopContractTest {

    private static ImmutableList<String> enumerate(Path root, String... candidates)
            throws IOException {
        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean found = ShaderPackSourceNames.findPresentSources(starts, root,
                AbsolutePackPath.fromAbsolutePath("/"),
                ImmutableList.copyOf(candidates));
        ImmutableList.Builder<String> names = ImmutableList.builder();
        for (AbsolutePackPath start : starts.build()) {
            names.add(start.getPathString());
        }
        assertEquals(found, !names.build().isEmpty(),
                "the return value must agree with whether anything enumerated");
        return names.build();
    }

    @Test
    void presentCandidatesEnumerateInCandidateOrder(@TempDir Path shaders)
            throws IOException {
        Files.writeString(shaders.resolve("composite.fsh"), "#version 120\n");
        Files.writeString(shaders.resolve("final.vsh"), "#version 120\n");
        Files.writeString(shaders.resolve("unrelated.txt"), "not a program\n");

        assertEquals(ImmutableList.of("/final.vsh", "/composite.fsh"),
                enumerate(shaders, "final.vsh", "deferred.fsh", "composite.fsh"),
                "present candidates enumerate in candidate order, absent ones skip");
    }

    @Test
    void extensionCaseSpellingsStillEnumerate(@TempDir Path shaders)
            throws IOException {
        Files.writeString(shaders.resolve("composite.FSH"), "#version 120\n");
        Files.writeString(shaders.resolve("final.Fsh"), "#version 120\n");
        Assumptions.assumeFalse(
                Files.isSameFile(shaders.resolve("composite.FSH"),
                        shaders.resolve("final.Fsh")),
                "case-insensitive filesystem: spellings cannot be told apart");

        assertEquals(ImmutableList.of("/composite.FSH", "/final.Fsh"),
                enumerate(shaders, "composite.fsh", "final.fsh"));
    }

    @Test
    void folderNamedLikeASourceIsSkippedNotEnumerated(@TempDir Path shaders)
            throws IOException {
        Files.createDirectories(shaders.resolve("composite.fsh"));
        Files.writeString(shaders.resolve("final.fsh"), "#version 120\n");

        assertEquals(ImmutableList.of("/final.fsh"),
                enumerate(shaders, "composite.fsh", "final.fsh"));
    }

    @Test
    void emptyAndMissingDirectoriesEnumerateNothing(@TempDir Path shaders)
            throws IOException {
        assertEquals(ImmutableList.of(), enumerate(shaders, "composite.fsh"));
        assertEquals(ImmutableList.of(),
                enumerate(shaders.resolve("no-such-dir"), "composite.fsh"));
    }

    @Test
    void fileWhereTheFolderShouldBeEnumeratesNothing(@TempDir Path tempDir)
            throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.writeString(shaders, "a file, not a folder\n");

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        assertFalse(ShaderPackSourceNames.findPresentSources(starts, shaders,
                AbsolutePackPath.fromAbsolutePath("/"),
                ImmutableList.of("composite.fsh")));
        assertTrue(starts.build().isEmpty());
    }
}
