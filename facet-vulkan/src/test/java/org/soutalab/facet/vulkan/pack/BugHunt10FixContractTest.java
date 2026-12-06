package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source-shape pins for the bug-hunt-10 fixes (BH10-1..BH10-5): each fix's
 * seat keeps its decided form - the batch capture reads the draw's live
 * lightmap decision instead of a hardcoded fullbright pair, the world-pass
 * tails classify into their phase programs, the shadow window runs in two
 * phases around the shadowtex1 snapshot, the window uniform ring is sized
 * to the frame's captured demand, and the model seat applies the batch
 * seat's block-entities classification rule.
 */
class BugHunt10FixContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    @Test
    void batchCaptureReadsTheLiveLightmapDecision() throws IOException {
        String recorder = source("org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("this.owner.facet$lightmapForCapture()"),
                "BH10-1: the batch capture seat reads the live lightmap decision");
        String adapter = source("org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        assertTrue(adapter.contains("facet$lightmapForCapture()"),
                "BH10-1: the backend adapter exposes the capture lightmap read");
        String copyReadSide = source("org/soutalab/facet/vulkan/CopyReadSide.java");
        assertTrue(copyReadSide.contains("facet$lightmapForCapture()"),
                "BH10-1: the copy read side carries the capture lightmap read");
    }

    /**
     * BH10-2, executed (issue #451): the three world-pass tail sections are
     * depth counters driven by the real bracket dispatch in
     * {@link org.soutalab.facet.vulkan.FramePassTimings}. Opening a bracket
     * must make its section answerable, nesting must keep it answerable, and
     * closing the outer bracket must close the section - with the timings
     * off, which is the shipping configuration the capture seat reads in.
     * This replaces the former source-grep pin of the three accessor names.
     */
    @Test
    void worldPassTailSectionsAreAnswerableWhileTheirBracketsAreOpen() {
        org.soutalab.facet.vulkan.FramePassTimings.begin("wpDestroyProgress");
        org.soutalab.facet.vulkan.FramePassTimings.begin("wpDestroyProgress");
        org.soutalab.facet.vulkan.FramePassTimings.begin("wpWorldBorder");
        org.soutalab.facet.vulkan.FramePassTimings.begin("wpRenderLast");
        try {
            assertTrue(org.soutalab.facet.vulkan.FramePassTimings.destroyProgressSectionActive(),
                    "BH10-2: destroy progress is active inside its bracket");
            assertTrue(org.soutalab.facet.vulkan.FramePassTimings.worldBorderSectionActive(),
                    "BH10-2: world border is active inside its bracket");
            assertTrue(org.soutalab.facet.vulkan.FramePassTimings.renderLastSectionActive(),
                    "BH10-2: RenderWorldLast is active inside its bracket");
            org.soutalab.facet.vulkan.FramePassTimings.end("wpDestroyProgress");
            assertTrue(org.soutalab.facet.vulkan.FramePassTimings.destroyProgressSectionActive(),
                    "BH10-2: a nested bracket keeps the section active until the outer close");
        } finally {
            org.soutalab.facet.vulkan.FramePassTimings.end("wpDestroyProgress");
            org.soutalab.facet.vulkan.FramePassTimings.end("wpWorldBorder");
            org.soutalab.facet.vulkan.FramePassTimings.end("wpRenderLast");
        }
        assertFalse(org.soutalab.facet.vulkan.FramePassTimings.destroyProgressSectionActive());
        assertFalse(org.soutalab.facet.vulkan.FramePassTimings.worldBorderSectionActive());
        assertFalse(org.soutalab.facet.vulkan.FramePassTimings.renderLastSectionActive());
    }

    /** BH10-5's signal, executed the same way: the block-entities bracket. */
    @Test
    void blockEntitiesSectionIsAnswerableWhileItsBracketIsOpen() {
        org.soutalab.facet.vulkan.FramePassTimings.begin("blockEntities");
        try {
            assertTrue(org.soutalab.facet.vulkan.FramePassTimings.blockEntitiesSectionActive(),
                    "BH10-5: block entities are active inside their bracket");
        } finally {
            org.soutalab.facet.vulkan.FramePassTimings.end("blockEntities");
        }
        assertFalse(org.soutalab.facet.vulkan.FramePassTimings.blockEntitiesSectionActive());
    }

    @Test
    void worldPassTailsClassifyIntoTheirPhasePrograms() throws IOException {
        String recorder = source("org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("InputKind.DESTROY"),
                "BH10-2: destroy-progress batches classify as DESTROY");
        assertTrue(recorder.contains("InputKind.WORLD_BORDER"),
                "BH10-2: world-border batches classify as WORLD_BORDER");
        String compiler = source("org/soutalab/facet/shader/compiler/FacetPackCompiler.java");
        assertTrue(compiler.contains("ProgramId.DamagedBlock"),
                "BH10-2: the catalog carries the damaged-block program id");
        assertTrue(compiler.contains("no free slot to discard it into"),
                "BH10-2: writes past a program's declared draw buffers are discarded "
                        + "into noWrite union slots (the damagedblock substitution's shape)");
    }

    @Test
    void shadowWindowFiltersCastersByPhase() throws IOException {
        String windows = source("org/soutalab/facet/vulkan/pack/PackLane2Windows.java");
        assertTrue(windows.contains("input.translucent() == translucentPhase"),
                "BH10-3: each shadow phase draws only the casters of its translucency");
        String environment = source("org/soutalab/facet/vulkan/pack/PackFrameEnvironment.java");
        assertTrue(environment.contains("boolean translucentPhase"),
                "BH10-3: the window interface carries the phase");
    }

    @Test
    void windowDrawRingIsSizedToTheFramesDemand() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        assertTrue(executor.contains("beginWindowFrame(slot, windowDrawDemand)"),
                "BH10-4: the frame head counts the sealed capture's window demand");
        assertTrue(executor.contains("windowDrawCapacity"),
                "BH10-4: the ring capacity follows the demand, not the fixed budget");
        assertTrue(executor.contains("RetiredWindowDrawRing"),
                "BH10-4: a replaced ring retires under the frames-in-flight discipline");
    }

    @Test
    void modelSeatAppliesTheBlockEntitiesRule() throws IOException {
        String modelReplay = source("org/soutalab/facet/vulkan/ModelReplay.java");
        assertTrue(modelReplay.contains("blockEntitiesSectionActive()"),
                "BH10-5: the model seat reads the block-entities section");
        assertTrue(modelReplay.contains("InputKind.TESR"),
                "BH10-5: model draws inside the section classify as TESR");
    }
}
