package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The terminal VERIFY line's lane-1 key set (glprobe evolution stage 1, design
 * section 4.4): a run whose terrain frontend never started used to print a short
 * {@code lane1 sections=0 (not started)} form that omitted every key the line's
 * readers key on - {@code refusedUploads}, {@code axisUsed} and the rest were not
 * zero in such a run, they were unreadable (the E7-generation absence this section
 * exists to close). These tests pin the fixed form: the not-started summary
 * carries the started summary's exact key set with zero values and names the
 * absence at the end, and the backend adapter's null branch is wired to it.
 */
final class Lane1NotStartedSummaryContractTest {

    /** The started summary's keys, in emission order: the draw stage's segment, then the frontend's. */
    private static final String[] STARTED_KEYS = {
            "sections", "visible", "lastPassQuads", "axisBytes", "generalBytes", "auxBytes",
            "blockEntities", "sections", "axisUsed", "generalUsed", "auxUsed", "refusedUploads",
            "refusedAxis", "refusedGeneral", "refusedAux", "refusedCap", "atlasCells", "texCells"};

    @Test
    void notStartedSummaryCarriesEveryStartedKeyAtZero() {
        String summary = Lane1TerrainFrontend.NOT_STARTED_SUMMARY;

        Set<String> keys = new TreeSet<>();
        Matcher matcher = Pattern.compile("([A-Za-z]+)=").matcher(summary);
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        assertEquals(new TreeSet<>(java.util.Arrays.asList(STARTED_KEYS)), keys,
                "the not-started form's key set is the started form's key set: " + summary);
        for (String key : STARTED_KEYS) {
            assertTrue(summary.contains(key + "=0"),
                    "every value is zero in a run that never started: " + key + " in " + summary);
        }
        assertTrue(summary.endsWith("(lane1 not started)"),
                "the absence is named at the end instead of the keys missing: " + summary);
    }

    @Test
    void adapterNullBranchIsWiredToTheFixedForm() throws IOException {
        String source = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java");

        assertTrue(source.contains("Lane1TerrainFrontend.NOT_STARTED_SUMMARY"),
                "the adapter's lane1 == null branch prints the fixed key set, "
                        + "not a short form that drops the readers' keys");
    }

    // -- helpers ----------------------------------------------------------------

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative), StandardCharsets.UTF_8);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("../..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        Path fromRepoRootModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromRepoRootModule)) {
            return fromRepoRootModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
