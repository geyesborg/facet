package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 Band B fix (facet-1494bandb-1219).
 *
 * <p>K19 leg verdict (issue #1494 comment 7848558852): the pause-open black
 * frame's content window seq337 holds exactly one draw, classified LANE1,
 * with no sampled image - its black is procedural, produced by the draw's
 * own vertex/uniform inputs. The only Lane 1 seats are in
 * {@code Lane1TerrainFrontend}; of those, the GPU-cull seat
 * ({@code drawPass}, {@code vkCmdDrawIndexedIndirectCount}) is the one whose
 * inputs are produced entirely by an earlier producer step: the cull
 * dispatch recorded into the frame slot's commands/counters buffers. That
 * seat issued the draw unconditionally - it never checked whether the cull
 * producer had ever recorded for the slot, so a slot with no producer
 * output could still emit a draw consuming uninitialised/stale commands.
 *
 * <p>The pure decision is executed directly below. The wiring check is a
 * source-shape contract (the code's shape is the contract, per the
 * repository rule): the guard only exists as wiring inside the device-bound
 * draw body, so no device-free call can execute it.
 */
class Discrim1494BandBContractTest {

    @Test
    void gpuCullDrawRequiresRecordedCullForSlot() {
        assertFalse(Lane1TerrainFrontend.gpuCullDrawReady(false),
                "a slot with no recorded cull must not issue the GPU-cull draw");
        assertTrue(Lane1TerrainFrontend.gpuCullDrawReady(true),
                "a slot with a recorded cull issues the GPU-cull draw as before");
    }

    @Test
    void drawPassGuardsOnSlotCullRecord() throws IOException {
        String src = sourceOf("Lane1TerrainFrontend.java");
        int drawPass = src.indexOf("public void drawPass(VulkanCommandStream stream, TerrainPassKind kind, int layer,");
        assertTrue(drawPass >= 0, "drawPass body must exist");
        int guard = src.indexOf("gpuCullDrawReady(", drawPass);
        int issue = src.indexOf("vkCmdDrawIndexedIndirectCount", drawPass);
        assertTrue(guard > drawPass && issue > guard,
                "drawPass must consult gpuCullDrawReady before issuing vkCmdDrawIndexedIndirectCount");
        String guardSeat = src.substring(guard, issue);
        assertTrue(guardSeat.contains("shadowCullRecorded[slot]") && guardSeat.contains("cullRecorded[slot]"),
                "the guard must read the slot's main and shadow cull records");
    }

    private static String sourceOf(String name) throws IOException {
        String repoRelative = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/" + name;
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }
}
