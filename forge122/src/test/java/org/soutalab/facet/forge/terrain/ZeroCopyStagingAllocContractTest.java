package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Source-shape pin for {@link ZeroCopyStaging#tryStage} (#1822, alloc5):
 * the per-layer run lengths are pure scratch (they feed only the total and
 * the cursor advances, and never escape into StagedSectionUpload — only
 * the run offsets do), so they are computed inline. The banned shape is
 * the contract here because an allocation of three {@code long[]} arrays
 * per staged section is invisible to the behavioural parity tests
 * ({@link ZeroCopyQuadParityTest} pins the staged bytes and layout).
 */
class ZeroCopyStagingAllocContractTest {

    @Test
    void tryStageAllocatesNoRunLengthScratchArrays() throws IOException {
        String source = readRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/terrain/ZeroCopyStaging.java");
        assertFalse(source.contains("axisRunLengths"),
                "run lengths must be computed inline, not materialized per staged section");
        assertFalse(source.contains("generalRunLengths"),
                "run lengths must be computed inline, not materialized per staged section");
        assertFalse(source.contains("lightRunLengths"),
                "run lengths must be computed inline, not materialized per staged section");
    }

    private static String readRepoFile(String repoRelative) throws IOException {
        Path cwd = Paths.get("").toAbsolutePath();
        for (Path base = cwd; base != null; base = base.getParent()) {
            Path candidate = base.resolve(repoRelative);
            if (Files.exists(candidate)) {
                return Files.readString(candidate);
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + cwd);
    }
}
