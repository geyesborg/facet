package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The DS PERF P-8 contract (ledger R-245): the pack route's per-frame
 * allocation group. The frame path used to allocate, per frame / per stage /
 * per window draw, the stage-name list, the shadow gather list, the feedback
 * output lists (via streams), the stage handle map, the pipeline cache key
 * string, the descriptor write list and its once-per-frame guard key. All of
 * them are now executor-held scratch, cleared at each use, or - for the
 * pipeline cache - a packed primitive key; every consumer reads its scratch
 * synchronously, so nothing escapes its seat.
 *
 * <p>The shape key is a pure function and is pinned behaviourally; the rest
 * are device-bound seats, pinned in source form in the manner of
 * {@link PackSsboArenaContractTest}. The {@code Write} records themselves are
 * deliberately untouched: they are immutable values whose factories the
 * liveness contract pins, so only the lists carrying them were reused.
 */
class PackPerFrameAllocationContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";
    private static final String DESCRIPTORS = ROOT + "pack/PackDescriptorManager.java";

    // ------------------------------------------------------------ shape key

    @Test
    @DisplayName("shape key: the same target shape gives the same key")
    void shapeKeyIsStable() {
        assertEquals(PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 37),
                PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 37));
    }

    @Test
    @DisplayName("shape key: every field the string key distinguished still distinguishes")
    void shapeKeySeparatesEveryField() {
        long base = PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 37);
        assertNotEquals(base, PackFrameExecutor.shapeKeyOf(1280, 1080, 4, 37),
                "width is part of the identity");
        assertNotEquals(base, PackFrameExecutor.shapeKeyOf(1920, 720, 4, 37),
                "height is part of the identity");
        assertNotEquals(base, PackFrameExecutor.shapeKeyOf(1920, 1080, 3, 37),
                "colour count is part of the identity");
        assertNotEquals(base, PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 0),
                "depth format is part of the identity, including no-depth");
        assertNotEquals(PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 0),
                PackFrameExecutor.shapeKeyOf(1920, 1080, 4, 37),
                "a depth-less shape never collides with a depth shape");
    }

    @Test
    @DisplayName("stage handle key: a null-view colour slot never shares pipelines with a real one (#1606)")
    void stageHandleKeySeparatesNullViewSlots() {
        var real = java.util.List.of(view(122), view(37), view(37));
        var inactiveThird = java.util.List.of(view(122), view(37), view(0));
        long base = PackFrameExecutor.stageHandleKeyOf(1280, 720, real, 126, false, 0);
        assertEquals(base, PackFrameExecutor.stageHandleKeyOf(1280, 720, real, 126, false, 0),
                "the same scope gives the same key");
        assertNotEquals(base,
                PackFrameExecutor.stageHandleKeyOf(1280, 720, inactiveThird, 126, false, 0),
                "same extent/count/depth but a null-view slot is a different pipeline set "
                        + "(VUID-vkCmdDraw-dynamicRenderingUnusedAttachments-08912)");
        assertNotEquals(base,
                PackFrameExecutor.stageHandleKeyOf(1280, 720, real, 126, true, 1),
                "the state bucket is part of the pipeline identity");
        assertEquals(base,
                PackFrameExecutor.stageHandleKeyOf(1280, 720, real, 126, false, 1),
                "with state specialization off the bucket does not split the cache");
    }

    private static org.soutalab.facet.core.frame.ActiveRenderTargets.RenderTargetView view(int format) {
        return new org.soutalab.facet.core.frame.ActiveRenderTargets.RenderTargetView(
                format == 0 ? 0L : 1L, format,
                org.soutalab.facet.core.frame.ActiveRenderTargets.LoadOp.LOAD,
                org.soutalab.facet.core.frame.ActiveRenderTargets.StoreOp.STORE);
    }

    // ------------------------------------------------------------ frame lists

    @Test
    @DisplayName("executor: the frame's stage list is scratch, reset per frame")
    void stagesRanIsScratch() throws IOException {
        String body = methodBody(read(EXECUTOR), "public boolean executeFrame(");
        assertTrue(body.contains("List<String> stagesRan = stagesRanScratch;"),
                "executeFrame reuses the executor's stage list");
        assertFalse(body.contains("List<String> stagesRan = new ArrayList"),
                "no per-frame stage list allocation remains");
    }

    @Test
    @DisplayName("executor: the shadow gather list is scratch")
    void shadowGatherIsScratch() throws IOException {
        String body = methodBody(read(EXECUTOR), "private void drawShadowWindow(");
        assertTrue(body.contains("shadowGatherScratch"),
                "the shadow window gathers into the executor's scratch list");
        assertFalse(body.contains("new ArrayList"),
                "no per-window gather list allocation remains");
    }

    @Test
    @DisplayName("executor: feedback outputs are computed by loop into scratch, not streams")
    void alternateOutputsAreScratch() throws IOException {
        String executor = read(EXECUTOR);
        assertFalse(executor.contains(".stream()"),
                "no stream pipeline remains on the executor's frame path");
        String gbuffer = methodBody(executor, "private void runGBufferStage(");
        assertTrue(gbuffer.contains("alternateOutputsOf("),
                "the gbuffer stage computes its feedback outputs via the scratch helper");
        String hand = methodBody(executor, "private void runHandStage(");
        assertTrue(hand.contains("alternateOutputsOf("),
                "the hand stage computes its feedback outputs via the scratch helper");
    }

    // ------------------------------------------------------------ stage target + pipeline cache

    @Test
    @DisplayName("executor: the stage handle map is scratch (the binder copies it)")
    void stageHandlesAreScratch() throws IOException {
        String body = methodBody(read(EXECUTOR), "private NonTerrainPackTarget stageTarget(");
        assertTrue(body.contains("stageHandlesScratch"),
                "stageTarget fills the executor's scratch handle map");
        assertFalse(body.contains("new LinkedHashMap"),
                "no per-stage handle map allocation remains");
    }

    @Test
    @DisplayName("executor: the pipeline cache lookup is primitive; the string key is miss-only")
    void pipelineLookupIsPrimitive() throws IOException {
        String body = methodBody(read(EXECUTOR), "private long nonTerrainPipeline(");
        int lookup = body.indexOf("byShape.get(shapeKey)");
        assertTrue(lookup >= 0, "the lookup goes through the packed shape key");
        int create = body.indexOf("createNonTerrainPipeline(");
        assertTrue(create > lookup, "the pipeline is created only on the miss path, after the lookup");
        assertFalse(body.contains("String cacheKey"),
                "the string cache key is built by the creation, never on the lookup path");
        assertFalse(body.contains("nonTerrainPipelines.get(cacheKey)"),
                "the cache is no longer keyed by the built string");
    }

    // ------------------------------------------------------------ descriptor writes

    @Test
    @DisplayName("executor: the once-per-frame write guard is a flag, not a string key")
    void writeGuardIsAFlag() throws IOException {
        String executor = read(EXECUTOR);
        assertFalse(executor.contains("writtenSets"),
                "the string-keyed written set is gone");
        String body = methodBody(executor, "private void bindSet(");
        assertTrue(body.contains("writtenBySlotSlice"),
                "bindSet consults the program's (slot, slice) flag");
        assertFalse(body.contains("\"@\" + slot"),
                "no per-call guard key string is built");
        assertTrue(executor.contains("info.writtenBySlotSlice = new boolean["),
                "the flags are sized once, after registration");
    }

    @Test
    @DisplayName("executor: frame head resets the write flags, not a set")
    void frameHeadResetsFlags() throws IOException {
        String body = methodBody(read(EXECUTOR), "public boolean executeFrame(");
        assertTrue(body.contains("Arrays.fill(info.writtenBySlotSlice, false)"),
                "every frame starts with all programs unwritten");
    }

    @Test
    @DisplayName("executor: descriptor resolution fills the scratch list")
    void resolveWritesIsScratch() throws IOException {
        String body = methodBody(read(EXECUTOR),
                "private List<PackDescriptorManager.Write> resolveWrites(");
        assertTrue(body.contains("writesScratch"),
                "resolveWrites fills the executor's scratch list");
        assertFalse(body.contains("new ArrayList"),
                "no per-resolution list allocation remains");
        assertTrue(body.contains("ssboArena.bufferHandle(binding.binding())"),
                "the arena still resolves by the declared binding number");
    }

    @Test
    @DisplayName("descriptor manager: writeSet allocates contiguous MemoryStack info buffers with no heap lists or arrays")
    void writeSetUsesArrays() throws IOException {
        String body = methodBody(read(DESCRIPTORS), "void writeSet(long set, List<Write> writes)");
        assertFalse(body.contains("new ArrayList"),
                "no per-call info lists remain in writeSet");
        assertFalse(body.contains("new VkDescriptorBufferInfo.Buffer["),
                "no per-call buffer info array allocation remains in writeSet");
        assertFalse(body.contains("new VkDescriptorImageInfo.Buffer["),
                "no per-call image info array allocation remains in writeSet");
        assertTrue(body.contains("VkDescriptorBufferInfo.calloc(bufferCount, stack)"),
                "buffer infos are allocated contiguously on the MemoryStack");
        assertTrue(body.contains("VkDescriptorImageInfo.calloc(imageCount, stack)"),
                "image infos are allocated contiguously on the MemoryStack");
    }

    // ------------------------------------------------------------ helpers

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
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
        Path fromNested = Paths.get("../..").resolve(repoRelative);
        if (Files.exists(fromNested)) {
            return fromNested;
        }
        throw new IllegalStateException("repo file not found: " + repoRelative);
    }

    @Test
    @DisplayName("shape key: injective over the realistic shape grid, fields never bleed")
    void shapeKeyIsInjectiveOverGrid() {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        int[] widths = {1, 640, 854, 1280, 1920, 2560, 3840, 7680};
        int[] heights = {1, 480, 720, 1080, 1440, 2160, 4320};
        int[] counts = {0, 1, 2, 4, 8, 16};
        int[] depths = {0, 37, 44, 124, 126, 130};
        for (int w : widths) {
            for (int h : heights) {
                for (int c : counts) {
                    for (int d : depths) {
                        long key = PackFrameExecutor.shapeKeyOf(w, h, c, d);
                        assertTrue(seen.add(key),
                                "collision at " + w + "x" + h + "/" + c + "/" + d);
                    }
                }
            }
        }
        assertEquals(widths.length * heights.length * counts.length * depths.length, seen.size());
        // Adjacent values in each field stay distinct (no field bleeds into
        // its neighbour at the boundary).
        for (int v = 0; v < 64; v++) {
            assertNotEquals(PackFrameExecutor.shapeKeyOf(v, 1080, 4, 37),
                    PackFrameExecutor.shapeKeyOf(v + 1, 1080, 4, 37));
            assertNotEquals(PackFrameExecutor.shapeKeyOf(1920, v, 4, 37),
                    PackFrameExecutor.shapeKeyOf(1920, v + 1, 4, 37));
            assertNotEquals(PackFrameExecutor.shapeKeyOf(1920, 1080, v, 37),
                    PackFrameExecutor.shapeKeyOf(1920, 1080, v + 1, 37));
            assertNotEquals(PackFrameExecutor.shapeKeyOf(1920, 1080, 4, v),
                    PackFrameExecutor.shapeKeyOf(1920, 1080, 4, v + 1));
        }
        // The zero shape is the zero key, distinct from every real shape above.
        assertEquals(0L, PackFrameExecutor.shapeKeyOf(0, 0, 0, 0));
        assertFalse(seen.contains(0L));
    }

    // ------------------------------------------------- frame state + wait stages (#1822 alloc8)

    private static final String RUNTIME = ROOT + "pack/ShaderPackRuntime.java";
    private static final String COORDINATOR = ROOT + "FrameCoordinator.java";
    private static final String FRAME_STATE =
            "facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/ShaderFrameState.java";

    @Test
    @DisplayName("runtime: the packet path copies into the per-slot frozen frame state, never deepCopy")
    void packetFrameStateIsFrozenSlotReuse() throws IOException {
        String runtime = read(RUNTIME);
        assertTrue(runtime.contains("frozenFrameStates"),
                "the runtime holds per-slot frozen frame states");
        assertTrue(runtime.contains("copyInto(frozenState)"),
                "the packet path copies the live state into the slot's frozen instance");
        assertFalse(runtime.contains("frameState().deepCopy()"),
                "no per-frame deepCopy allocation remains on the packet path");
        String state = read(FRAME_STATE);
        assertTrue(state.contains("public void copyInto(ShaderFrameState target)"),
                "ShaderFrameState offers the allocation-free copy");
        assertTrue(state.contains("target.biomeIdsByDefine.clear();"),
                "copyInto clears the target map first so no stale entry carries over");
    }

    @Test
    @DisplayName("coordinator: the present-acquire wait stages are one shared constant")
    void presentAcquireWaitStagesAreConstant() throws IOException {
        String coordinator = read(COORDINATOR);
        assertTrue(coordinator.contains("private static final int[] PRESENT_ACQUIRE_WAIT_STAGES"),
                "the wait stages live in one shared constant");
        assertFalse(coordinator.contains("stageArray = new int[]"),
                "no per-submit wait-stage array allocation remains");
        assertFalse(coordinator.contains("? new int[] {"),
                "no conditional per-submit wait-stage array allocation remains");
    }
}
