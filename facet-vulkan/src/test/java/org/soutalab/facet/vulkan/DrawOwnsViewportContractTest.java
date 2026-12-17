package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every immediate draw issues its own viewport and scissor; the recorder no longer states a pass default at the
 * window head, the off-target pass begin, a reopened pass or the flush tail. The first tests execute
 * {@link Lane2ImmediateRecorder#facet$viewportOrArea}. The rest are source-shape pins, allowed by AGENTS.md because
 * the code's shape is the contract here: the immediate recorder issues the pass area only through the shared setter
 * (whose callers outside it are the terrain seats), the group and model-run paths take a viewport for every draw, and
 * every pipeline that reads a dynamic viewport is drawn by code that sets one (a new one must set its own viewport
 * or be added to the audited set after checking where its viewport comes from).
 */
class DrawOwnsViewportContractTest {

    private static final String VULKAN = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";

    @Test
    void aDrawsOwnViewportIsKept() {
        int[] own = {-10, 20, 1281, 720};
        int[] scratch = new int[4];
        assertSame(own, Lane2ImmediateRecorder.facet$viewportOrArea(own, 1280, 720, scratch));
    }

    @Test
    void aDrawWithoutAViewportTakesTheFullArea() {
        int[] scratch = new int[4];
        assertArrayEquals(new int[] {0, 0, 512, 512},
                Lane2ImmediateRecorder.facet$viewportOrArea(null, 512, 512, scratch));
        assertArrayEquals(new int[] {0, 0, 854, 480},
                Lane2ImmediateRecorder.facet$viewportOrArea(new int[] {1, 2}, 854, 480, scratch));
    }

    @Test
    void theImmediateRecorderStatesNoPassDefault() throws IOException {
        String recorder = read(VULKAN + "Lane2ImmediateRecorder.java");
        assertEquals(1, count(recorder, "setViewportAndScissor(stack, "),
                "only the two-argument overload's delegation remains; no seat issues the pass area");
        assertFalse(recorder.contains("groupViewportNarrowed"), "nothing restores a pass default after a flush");
    }

    @Test
    void groupAndModelRunPathsIssueAViewportForEveryDraw() throws IOException {
        String recorder = read(VULKAN + "Lane2ImmediateRecorder.java");
        String groupSeat = "int[] viewport = facet$viewportOrArea(group.viewportValues, areaWidth, areaHeight,";
        assertTrue(recorder.contains(groupSeat),
                "a group without a viewport takes the full area instead of returning without one");
        assertTrue(recorder.contains("int[] runViewport = facet$viewportOrArea(this.pendingModelViewportValues,"),
                "a model run without a viewport takes the full area");
    }

    @Test
    void dynamicViewportPipelinesAreDrawnOnlyByAuditedCode() throws IOException {
        // Files declaring a dynamic viewport without setting one themselves. Each was checked: the immediate records
        // pipelines and VulkanModelInstances are drawn by Lane2ImmediateRecorder after facet$setGroupViewport /
        // facet$issueViewportScissor; the Lane 1 terrain frontend after VulkanBackendAdapter's terrain seats set the
        // pass area (or by the terrain worker, which sets its own).
        Set<String> audited = Set.of(
                "VulkanImmediateBlockRecordsPipeline.java",
                "VulkanImmediateColourRecordsPipeline.java",
                "VulkanImmediateItemRecordsPipeline.java",
                "VulkanImmediateParticleRecordsPipeline.java",
                "VulkanImmediateTextureRecordsPipeline.java",
                "VulkanModelInstances.java",
                "Lane1TerrainFrontend.java");
        List<String> unaudited = new ArrayList<>();
        try (Stream<Path> files = Files.walk(repoPath(VULKAN))) {
            for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String source = Files.readString(file);
                boolean declares = source.contains("VK_DYNAMIC_STATE_VIEWPORT");
                boolean sets = source.contains("vkCmdSetViewport")
                        || source.contains("FullscreenPassPipeline.viewport")
                        || source.contains("setViewportAndScissor");
                String name = file.getFileName().toString();
                if (declares && !sets && !audited.contains(name)) {
                    unaudited.add(name);
                }
            }
        }
        assertTrue(unaudited.isEmpty(),
                () -> "pipelines reading an inherited viewport outside the audit: " + unaudited);
    }

    private static int count(String source, String needle) {
        int n = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + needle.length())) {
            n++;
        }
        return n;
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(repoPath(repoRelative)).replace("\r\n", "\n");
    }

    private static Path repoPath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        return Paths.get("..").resolve(repoRelative);
    }
}
