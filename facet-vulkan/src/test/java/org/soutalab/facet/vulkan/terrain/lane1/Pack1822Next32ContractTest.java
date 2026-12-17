package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next32 bundle: the remaining conditional census
 * seats left after PR #1997/#1998 landed, each premise-checked for
 * retention before conversion.
 *
 * <p>Converted (retention premise: the value is consumed synchronously
 * by the caller and retained nowhere):
 * <ul>
 *   <li>{@code PackFrameExecutor.recordArenaZeroFills} and the two
 *       fallback-note replays in {@code bindSet} / {@code tryGraphBind}
 *       now walk their lists by index, so the per-call iterator
 *       allocation is gone. The replayed lists themselves are retained
 *       (see below) and are not touched.</li>
 *   <li>{@code LightGridBuilder.Result} is a mutable carrier re-armed
 *       per build on the per-thread scratch (the {@code PointLight}
 *       shape). Both main-source callers extract the four ints into
 *       their own fields synchronously.</li>
 *   <li>{@code ShadowCullGpuParams.Packed} is a mutable carrier
 *       re-armed per {@code pack} call on a per-thread scratch. Both
 *       frontend call sites write the push constants synchronously
 *       before returning, with no intervening {@code pack} call.</li>
 * </ul>
 *
 * <p>Deliberately NOT converted (retention premise fails): the two
 * {@code new ArrayList<>(fallbackCaptureScratch)} snapshots in
 * {@code bindSet} / {@code tryGraphBind}. The snapshot is stored -
 * beside a program's descriptor snapshot in
 * {@code ProgramInfo.fallbackNotesBySlotSlice}, or in a compiled-graph
 * {@code Variant.fallbackNotes} - and replayed on later frames, long
 * after the scratch list is cleared and refilled by the next
 * resolution. Reusing the scratch (or any shared list) there would
 * corrupt the stored notes, so the copy stays; this test pins its
 * presence.
 *
 * <p>The {@code Result} / {@code Packed} behaviour is exercised
 * directly (device-free pure code). The executor seats are
 * device-bound, so for them the contract is the allocation shape
 * itself and the pins are structural, in the style of
 * {@code Pack1822Next31ContractTest}.
 */
class Pack1822Next32ContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + signature);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = source.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    // ---- LightGridBuilder.Result: behaviour of the reused carrier ----

    @Test
    @DisplayName("Result: build/emptyResult re-arm one per-thread carrier with correct values")
    void resultCarrierIsReusedAndRearmed() {
        try (java.lang.foreign.Arena arena = java.lang.foreign.Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(LightGridBuilder.UBO_BYTES);
            MemorySegment masks = arena.allocate(LightGridBuilder.CLUSTER_MASK_BYTES);
            LightGridBuilder.Result first = LightGridBuilder.build(
                    List.of(new LightGridBuilder.PointLight(8, 64, 8, 16, 1, 1, 1, 1)),
                    8, 64, 8, ubo, masks);
            assertEquals(1, first.lightCount());
            int originX = first.originX();
            int originY = first.originY();
            int originZ = first.originZ();

            LightGridBuilder.Result second = LightGridBuilder.emptyResult(8, 64, 8);
            assertSame(first, second, "build/emptyResult hand out the per-thread carrier");
            assertEquals(0, second.lightCount());
            assertEquals(originX, second.originX());
            assertEquals(originY, second.originY());
            assertEquals(originZ, second.originZ());

            LightGridBuilder.Result standalone = new LightGridBuilder.Result(3, 1, 2, 3);
            assertNotSame(second, standalone,
                    "the public constructor still allocates a standalone instance");
            assertEquals(new LightGridBuilder.Result(0, originX, originY, originZ), second,
                    "value equality survives the carrier conversion");
            assertEquals(3, standalone.lightCount(),
                    "a standalone instance is not re-armed by later builds");
        }
    }

    // ---- ShadowCullGpuParams.Packed: behaviour of the reused carrier ----

    private static FrustumPlanes box(float e) {
        return FrustumPlanes.of(new float[]{
                1, 0, 0, e, -1, 0, 0, e,
                0, 1, 0, e, 0, -1, 0, e,
                0, 0, 1, e, 0, 0, -1, e});
    }

    private static MemorySegment newUbo() {
        return MemorySegment.ofBuffer(
                ByteBuffer.allocateDirect(ShadowCullGpuParams.UBO_BYTES).order(ByteOrder.LITTLE_ENDIAN));
    }

    @Test
    @DisplayName("Packed: pack re-arms one per-thread carrier; push constants keep the mask")
    void packedCarrierIsReusedAndRearmed() {
        CameraPose poseA = new CameraPose(0, 0, 0, 45, 30);
        CameraPose poseB = new CameraPose(0, 0, 0, 90, 0);
        ShadowCullGpuParams.Packed first = ShadowCullGpuParams.pack(
                newUbo(), null, box(64), poseA, null, null, 160, -1);
        assertEquals(ShadowCullGpuParams.faceKeepMask(poseA), first.faceKeepMask());

        ShadowCullGpuParams.Packed second = ShadowCullGpuParams.pack(
                newUbo(), null, box(64), poseB, null, null, 160, -1);
        assertSame(first, second, "pack hands out the per-thread carrier");
        assertEquals(ShadowCullGpuParams.faceKeepMask(poseB), second.faceKeepMask(),
                "the second pack re-arms the mask");

        ByteBuffer push = second.writePushConstants(
                ByteBuffer.allocate(ShadowCullGpuParams.PUSH_BYTES), 29, 32768);
        assertEquals(29, push.getInt());
        assertEquals(32768, push.getInt());
        assertEquals(ShadowCullGpuParams.faceKeepMask(poseB), push.getInt());
    }

    // ---- PackFrameExecutor seats: structural pins ----

    @Test
    @DisplayName("zero fills: recordArenaZeroFills walks the drained list by index")
    void zeroFillsUseIndexLoop() throws IOException {
        String body = methodBody(read(EXECUTOR), "private void recordArenaZeroFills(");
        assertTrue(body.contains("for (int i = 0; i < fills.size(); i++)"),
                "the drained fills are walked by index");
        assertFalse(body.contains("for (PackSsboArena.PendingZeroFill fill : fills)"),
                "the iterator-allocating for-each must not come back");
    }

    @Test
    @DisplayName("fallback notes: both replays walk by index; the retained snapshots stay copies")
    void fallbackNotesLoopsAndRetainedSnapshots() throws IOException {
        String executor = read(EXECUTOR);
        String bindSet = methodBody(executor, "private void bindSet(");
        assertTrue(bindSet.contains("for (int i = 0; i < notes.size(); i++)"),
                "bindSet replays the stored notes by index");
        String graphBind = methodBody(executor, "private boolean tryGraphBind(");
        assertTrue(graphBind.contains("for (int i = 0; i < variant.fallbackNotes.size(); i++)"),
                "tryGraphBind replays the variant's notes by index");
        assertEquals(2, occurrences(executor, "new java.util.ArrayList<>(fallbackCaptureScratch)"),
                "retention premise: both resolutions keep an independent snapshot copy "
                        + "of the capture scratch (stored beside the snapshot / in the variant "
                        + "and replayed on later frames); it must not become a shared list");
    }
}
