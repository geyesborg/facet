package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Wiring contract for q-facet-v040-1896: the FullFrameRenderThread replay seat
 * ({@code facet$replayLane1Pass}) must carry the same terrain-worker branch as the
 * inline seat. Before this wiring, the replay seat was the only terrain route under
 * the default configuration (FullFrameRenderThread defaults ON) and it had no worker
 * branch at all, so the {@code facet.vulkan.terrainWorkerProto} prototype could never
 * fire on any GPU and its overlap instrument stayed silent.
 *
 * <p>Source-shape exception (per AGENTS.md): this test is a grep over the adapter
 * source because the contract itself is a call-site shape - which seat calls
 * {@code submitTerrainWorkerPass} / {@code executeTerrainWorkerPass} and what flag
 * reaches {@code beginRendering}. No device-free execution can prove that, since
 * reaching the seat requires a live Vulkan frame loop. The worker handoff itself
 * (queue, ticket, overlap math) is executed for real in
 * {@code TerrainRenderWorkerContractTest}.
 */
final class ReplayTerrainWorkerWiringContractTest {

    private static String adapterSource() throws IOException {
        Path path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        if (!Files.exists(path)) {
            path = Path.of("src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static String seatBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "seat not found: " + signature);
        int end = source.indexOf("\n    void ", start + signature.length());
        if (end < 0) {
            end = source.indexOf("\n    private ", start + signature.length());
        }
        assertTrue(end > start, "seat end not found: " + signature);
        return source.substring(start, end);
    }

    @Test
    void replaySeatSubmitsAndExecutesTerrainWorker() throws IOException {
        String replay = seatBody(adapterSource(), "void facet$replayLane1Pass(");
        assertTrue(replay.contains("terrainWorkerProtoEnabled()"),
                "replay seat must evaluate the terrain worker probe");
        assertTrue(replay.contains("submitTerrainWorkerPass("),
                "replay seat must submit the terrain worker pass");
        assertTrue(replay.contains("executeTerrainWorkerPass("),
                "replay seat must execute the terrain worker's secondary buffer");
        assertTrue(replay.contains("useTerrainWorker);"),
                "replay seat must pass the worker flag to beginRendering (secondary contents)");
    }

    @Test
    void replaySeatKeepsInlineFallback() throws IOException {
        String replay = seatBody(adapterSource(), "void facet$replayLane1Pass(");
        assertTrue(replay.contains("frontend.recordPass("),
                "replay seat must keep the inline recordPass fallback when the worker is off");
    }
}
