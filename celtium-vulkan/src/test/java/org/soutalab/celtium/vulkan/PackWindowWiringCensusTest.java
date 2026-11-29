package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pack window's seat census (Q-B ruling, OPUS-PACK-RUNTIME-RULING-2026-11-29,
 * acceptance B2), pinned by source reading in the house style (see
 * {@link BatchSinkPushReadWiringTest}): every write entry that can reach the frame
 * target during the world pass must consult the window, and this test is the list -
 * a seat added later without a gate fails here until it is wired and entered. The
 * seats, and their dispositions:
 *
 * <ul>
 *   <li>frame head pick - {@code FrameCoordinator.pickFrameTemplate}: always the
 *       fixed template; the pack template is promotion-only (B1).</li>
 *   <li>promotion - {@code ShaderPackRuntime.recordSeatedFrame} promotes through the
 *       seat's {@code PackFrameSink} only when the recording succeeded and
 *       {@code PackFrameExecutor.lastFrameFinalCompleted()} holds.</li>
 *   <li>window close - {@code ShaderPackAccess.onWorldPassEnd} (the mixin's
 *       renderWorld RETURN injection) and {@code ShaderPackRuntime.endNativeFrame}
 *       (every frame exit path).</li>
 *   <li>Lane 1 terrain - {@code VulkanBackendAdapter.celtium$lane1DrawLayer} head.</li>
 *   <li>Lane 2 world draws - {@code Lane2ImmediateRecorder}'s two flush funnels,
 *       through {@code celtium$dropPackWindowMainGroups}.</li>
 *   <li>frame-target clears - {@code GllessFrameTarget.applyGameClears} (the frame
 *       side) and {@code VulkanDirectGlSink}'s framebuffer-0 clear (Lane 3).</li>
 *   <li>Lane 3 overlays - {@code VulkanDirectGlSink.submitDraw}'s main-target branch
 *       counts and passes.</li>
 * </ul>
 *
 * Not frame-target seats, deliberately ungated: the pair-image clears inside
 * {@code GllessFrameTarget} (they write off-target pair images, not the frame image)
 * and the post chain ({@code VanillaPostExecutor} already refuses while a pack frame
 * is open).
 */
class PackWindowWiringCensusTest {

    private static final String VULKAN =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/";
    private static final String FORGE =
            "forge122/src/main/java/org/soutalab/celtium/forge/";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void headPickHasNoPackInput() throws IOException {
        String frame = read(VULKAN + "FrameCoordinator.java");
        assertFalse(frame.contains("beginFrame(boolean packActive"),
                "the frame head must not take a pack-active input (Q-B: promotion only)");
        assertFalse(frame.contains("selectTemplate(boolean packActive"),
                "the template pick must not take a pack-active input (Q-B: promotion only)");
        assertTrue(frame.contains("promoteToPackTemplate"),
                "the coordinator carries the promotion seat");
        assertTrue(frame.contains("public boolean packWindowOpen()"),
                "the coordinator carries the window read");
    }

    @Test
    void promotionIsWiredToTheRecordingOutcome() throws IOException {
        String runtime = read(VULKAN + "pack/ShaderPackRuntime.java");
        assertTrue(runtime.contains("PackFrameSink"),
                "the native seat holds the frame owner's promotion sink");
        assertTrue(runtime.contains("lastFrameFinalCompleted()"),
                "promotion is conditioned on the final stage completing");
        assertTrue(runtime.contains("sink.promote(frameId)"),
                "a successful seated recording promotes its frame");
        assertTrue(runtime.contains("endPackWindow()"),
                "the runtime carries the world-pass-return window close");
        String executor = read(VULKAN + "pack/PackFrameExecutor.java");
        assertTrue(executor.contains("lastFrameFinalCompleted"),
                "the executor reports whether its final stage completed");
    }

    @Test
    void windowCloseIsWiredToTheWorldPassReturn() throws IOException {
        String access = read(FORGE + "ui/ShaderPackAccess.java");
        assertTrue(access.contains("onWorldPassEnd()"),
                "the forge access carries the world-pass-end entry");
        assertTrue(access.contains("ShaderPackRuntime.endPackWindow()"),
                "the world-pass end closes the window through the runtime seat");
        String mixin = read(FORGE + "mixin/core/EntityRendererMixin.java");
        assertTrue(mixin.contains("onWorldPassEnd()"),
                "the renderWorld RETURN injection calls the world-pass end");
    }

    @Test
    void lane1TerrainConsultsTheWindow() throws IOException {
        String adapter = read(VULKAN + "VulkanBackendAdapter.java");
        assertTrue(adapter.contains("frameCoordinator.packWindowOpen()"),
                "the Lane 1 layer entry consults the window");
        assertTrue(adapter.contains("notePackSuppressedTerrain()"),
                "a suppressed Lane 1 layer is counted");
    }

    @Test
    void lane2FlushFunnelsConsultTheWindow() throws IOException {
        String recorder = read(VULKAN + "Lane2ImmediateRecorder.java");
        assertTrue(occurrences(recorder, "celtium$dropPackWindowMainGroups()") >= 3,
                "the drop helper is defined and called from both flush funnels");
        assertTrue(recorder.contains("notePackSuppressedLane2"),
                "suppressed Lane 2 batches are counted on the frame");
    }

    @Test
    void frameTargetClearsConsultTheGate() throws IOException {
        String frameTarget = read(VULKAN + "GllessFrameTarget.java");
        assertTrue(frameTarget.contains("FrameCoordinator.packClearGateAny(color)"),
                "the frame side's clear application consults the gate");
        String sink = read(VULKAN + "VulkanDirectGlSink.java");
        assertTrue(sink.contains("FrameCoordinator.packClearGateAny("),
                "the Lane 3 framebuffer-0 clear consults the gate");
    }

    @Test
    void lane3OverlaysAreCounted() throws IOException {
        String sink = read(VULKAN + "VulkanDirectGlSink.java");
        assertTrue(sink.contains("FrameCoordinator.packWindowOpenAny()"),
                "the Lane 3 main-target draw reads the window");
        assertTrue(sink.contains("FrameCoordinator.notePackLane3OverlayAny()"),
                "a Lane 3 overlay draw during the window is counted");
    }

    @Test
    void verifyLineCarriesTheWindowCensus() throws IOException {
        String diagnostics = read(VULKAN + "BackendDiagnostics.java");
        assertTrue(diagnostics.contains("packTemplateFrames="),
                "the verification line carries the promotion count");
        assertTrue(diagnostics.contains("packWindowSuppressed=[clear="),
                "the verification line carries the suppression census");
        assertTrue(diagnostics.contains("packWindowLane3Overlays="),
                "the verification line carries the overlay count");
        assertTrue(diagnostics.contains("packPostFinalClears="),
                "the verification line carries the post-final clear count");
        assertTrue(diagnostics.contains("packPromotionMismatch="),
                "the verification line carries the promotion mismatch count");
    }
}
