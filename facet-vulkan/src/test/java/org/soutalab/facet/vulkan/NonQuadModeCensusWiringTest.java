package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The non-quad emitter census (R-23 strip/fan occurrence census, completion-legs addendum 2
 * item D): the drain's one non-quad branch counts every group it sends to the emitter by GL
 * mode, the emitter counts the groups it drew itself, and the verification summary prints the
 * pair. The drawpath audit (DP-12) added the delegation and drop columns, so the summary now
 * prints all four and the per-mode identity closes structurally.
 * <p>
 * Execution tests exercise the real {@link Lane2ImmediateRecorder} and {@link BackendDiagnostics}
 * classes:
 * <ul>
 *   <li>The four census counters are live {@code long[8]} mode arrays on the recorder.</li>
 *   <li>{@code facet$delegateNonQuadToDirect} counts a dropped direct draw in
 *   {@code nonQuadDroppedByMode[group.drawMode]} beside {@code batchDroppedDraws}, returns the
 *   direct draw's {@code false}, never touches the delegated or emitted columns, and leaves
 *   out-of-range modes uncounted rather than throwing.</li>
 *   <li>{@code facet$emitNonQuadGroup} forwards to the direct-draw delegation when its inputs
 *   are missing, so the group lands in the dropped column and the emitted column stays zero
 *   even though the emitter was entered.</li>
 *   <li>{@link BackendDiagnostics#verificationSummary()} prints {@code facet/nonQuadByMode[...]}
 *   with the live per-mode counts of all four columns, omitting zero modes.</li>
 * </ul>
 * Two minimal structural exceptions remain per {@code docs/test-contracts.md} for device-bound
 * seats that CPU tests cannot drive:
 * <ol>
 *   <li>The offered increment inside {@code drawPendingImmediate}'s non-quad branch (the drain
 *   binds pipelines and descriptor sets on a live frame command buffer).</li>
 *   <li>The emitted increment's ordering inside {@code facet$emitNonQuadGroup} - after the
 *   emitter's own {@code vkCmdDrawIndexed} issuance, past the record-refusal and delegation
 *   returns - and the delegation helper's successful-draw half (both require a live twin
 *   pipeline, batch ring, and frame command buffer).</li>
 * </ol>
 */
class NonQuadModeCensusWiringTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String BACKEND = ROOT + "Lane2ImmediateRecorder.java";

    private record Harness(
            BackendDiagnostics reports,
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel) {
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Harness newHarness() {
        try {
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "submitReasons", new java.util.LinkedHashMap<String, Integer>());
            setField(context, "retiredSlabBuffers", new java.util.ArrayList<>());
            setField(context, "deviceLocalSlabsByType", new java.util.HashMap<>());
            setField(context, "hostVisibleSlabsByType", new java.util.HashMap<>());
            setField(context, "deviceLocalImageSlabsByType", new java.util.HashMap<>());
            setField(context, "frameTargetImageSlabsByType", new java.util.HashMap<>());
            setField(context, "flushBatchedSubmitCallers", new long[VulkanContext.FlushSubmitCaller.values().length]);
            setField(context, "uploadBytesByKind", new long[2]);
            setField(context, "uploadCopiesByKind", new long[2]);
            setField(context, "pendingUploads", new java.util.ArrayList<>());
            setField(context, "pendingBatchedSubmits", new java.util.ArrayList<>());

            BackendDiagnostics reports = new BackendDiagnostics();
            FrameCoordinator frame = new FrameCoordinator(context, reports);
            Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
            PresentSwapchain present = new PresentSwapchain(frame, funnel);
            VulkanBackendAdapter owner = TestInstances.allocate(VulkanBackendAdapter.class);
            setField(owner, "modelGeometry", new ModelGeometryCache());
            CopyReadSide copyReadSide = new CopyReadSide(frame, funnel, present);
            setField(owner, "textureCopyService", copyReadSide.textureCopyService);
            funnel.modelStats = new ModelStatistics(owner.modelGeometry);
            frame.funnel = funnel;
            frame.presentSwapchain = present;
            frame.owner = owner;
            frame.commandBuffer = TestInstances.allocate(VkCommandBuffer.class);
            frame.commandState = new VulkanCommandBufferState(0L);
            funnel.presentSwapchain = present;
            funnel.owner = owner;
            present.seatOwner = owner;
            reports.bind(frame, funnel, present, owner);
            return new Harness(reports, frame, funnel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("the census counters are live long[8] mode arrays on the recorder")
    void countersAreModeArrays() {
        Harness h = newHarness();

        assertEquals(8, h.funnel.nonQuadOfferedByMode.length, "offered is a long[8] indexed by GL mode");
        assertEquals(8, h.funnel.nonQuadEmittedByMode.length, "emitted is a long[8] indexed by GL mode");
        assertEquals(8, h.funnel.nonQuadDelegatedByMode.length, "delegated is a long[8] indexed by GL mode");
        assertEquals(8, h.funnel.nonQuadDroppedByMode.length, "dropped is a long[8] indexed by GL mode");
        for (int mode = 0; mode < 8; mode++) {
            assertEquals(0L, h.funnel.nonQuadOfferedByMode[mode], "offered starts zeroed");
            assertEquals(0L, h.funnel.nonQuadEmittedByMode[mode], "emitted starts zeroed");
            assertEquals(0L, h.funnel.nonQuadDelegatedByMode[mode], "delegated starts zeroed");
            assertEquals(0L, h.funnel.nonQuadDroppedByMode[mode], "dropped starts zeroed");
        }
    }

    @Test
    @DisplayName("a dropped delegation counts per mode beside batchDroppedDraws and answers false")
    void delegationDropCountsPerMode() throws ReflectiveOperationException {
        Harness h = newHarness();
        ByteBuffer push = ByteBuffer.allocate(64);
        PreparedImmediate emptyPrepared = TestInstances.allocate(PreparedImmediate.class);

        ImmediateGroup strip = TestInstances.allocate(ImmediateGroup.class);
        strip.drawMode = GL11.GL_TRIANGLE_STRIP;
        assertFalse(h.funnel.facet$delegateNonQuadToDirect(strip, null, emptyPrepared, push),
                "a dropped delegation must return the direct draw's false");
        assertEquals(1L, h.funnel.batchDroppedDraws,
                "the direct draw's drop increments batchDroppedDraws");
        assertEquals(1L, h.funnel.nonQuadDroppedByMode[GL11.GL_TRIANGLE_STRIP],
                "the dropped delegation lands in the group's own mode column");
        assertEquals(0L, h.funnel.nonQuadDelegatedByMode[GL11.GL_TRIANGLE_STRIP],
                "a dropped group is never delegated");
        assertEquals(0L, h.funnel.nonQuadEmittedByMode[GL11.GL_TRIANGLE_STRIP],
                "a delegated group is never emitted");
        for (int mode = 0; mode < 8; mode++) {
            if (mode != GL11.GL_TRIANGLE_STRIP) {
                assertEquals(0L, h.funnel.nonQuadDroppedByMode[mode],
                        "no other mode column moves: " + mode);
            }
        }

        ImmediateGroup outOfRange = TestInstances.allocate(ImmediateGroup.class);
        outOfRange.drawMode = 8;
        assertFalse(h.funnel.facet$delegateNonQuadToDirect(outOfRange, null, emptyPrepared, push),
                "an out-of-range mode still returns the direct draw's outcome");
        assertEquals(2L, h.funnel.batchDroppedDraws,
                "the direct draw's drop is still counted in batchDroppedDraws");
        for (int mode = 0; mode < 8; mode++) {
            long expected = mode == GL11.GL_TRIANGLE_STRIP ? 1L : 0L;
            assertEquals(expected, h.funnel.nonQuadDroppedByMode[mode],
                    "mode 8 is outside the census arrays and increments nothing: " + mode);
        }
    }

    @Test
    @DisplayName("the emitter forwards missing inputs to the direct-draw delegation, dropping per mode")
    void emitterDelegatesOnMissingInputs() throws ReflectiveOperationException {
        Harness h = newHarness();
        ByteBuffer push = ByteBuffer.allocate(64);
        PreparedImmediate emptyPrepared = TestInstances.allocate(PreparedImmediate.class);

        ImmediateGroup fan = TestInstances.allocate(ImmediateGroup.class);
        fan.drawMode = GL11.GL_TRIANGLE_FAN;
        assertFalse(h.funnel.facet$emitNonQuadGroup(fan, null, emptyPrepared, push),
                "the emitter must return false when the delegation drops the group");
        assertEquals(1L, h.funnel.batchDroppedDraws,
                "the delegation's drop increments batchDroppedDraws");
        assertEquals(1L, h.funnel.nonQuadDroppedByMode[GL11.GL_TRIANGLE_FAN],
                "the forwarded group lands in the dropped column for its mode");
        assertEquals(0L, h.funnel.nonQuadEmittedByMode[GL11.GL_TRIANGLE_FAN],
                "the delegation returns before the emitted count: the emitter did not draw");
        assertEquals(0L, h.funnel.nonQuadDelegatedByMode[GL11.GL_TRIANGLE_FAN],
                "a dropped group is never counted delegated");
    }

    @Test
    @DisplayName("FACET_VERIFY prints all four census columns with live per-mode counts")
    void summaryPrintsLiveModeCounts() {
        Harness h = newHarness();
        h.funnel.nonQuadOfferedByMode[GL11.GL_TRIANGLE_STRIP] = 3L;
        h.funnel.nonQuadEmittedByMode[GL11.GL_TRIANGLE_FAN] = 2L;
        h.funnel.nonQuadDelegatedByMode[GL11.GL_TRIANGLE_STRIP] = 7L;
        h.funnel.nonQuadDroppedByMode[GL11.GL_TRIANGLES] = 11L;

        String summary = h.reports.verificationSummary();

        assertTrue(summary.contains("facet/nonQuadByMode["),
                "VERIFY carries the census field: " + summary);
        assertTrue(summary.contains("offered=GL_TRIANGLE_STRIP=3"),
                "VERIFY prints the live offered count by mode: " + summary);
        assertTrue(summary.contains("emitted=GL_TRIANGLE_FAN=2"),
                "VERIFY prints the live emitted count by mode: " + summary);
        assertTrue(summary.contains("delegated=GL_TRIANGLE_STRIP=7"),
                "VERIFY prints the live delegated count by mode: " + summary);
        assertTrue(summary.contains("dropped=GL_TRIANGLES=11"),
                "VERIFY prints the live dropped count by mode: " + summary);

        h.funnel.nonQuadOfferedByMode[GL11.GL_TRIANGLE_STRIP] = 4L;
        String updated = h.reports.verificationSummary();
        assertTrue(updated.contains("offered=GL_TRIANGLE_STRIP=4"),
                "VERIFY reads the counters live, not a snapshot: " + updated);
        assertFalse(updated.contains("GL_QUADS"),
                "zero-counted modes are omitted from the census print: " + updated);
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) -----------

    /**
     * Structural exception: the offered increment's seat inside {@code drawPendingImmediate}
     * cannot execute on a CPU-only harness - the drain binds pipelines, descriptor sets and
     * meshes on a live frame command buffer before reaching the non-quad branch. The counter
     * array itself, the summary print and the emitter-side columns are executed directly above.
     */
    @Test
    @DisplayName("structural: offered counts at the drain's non-quad branch, before the emitter call")
    void offeredCountsAtTheDrainBranch() throws IOException {
        String backend = read(BACKEND);
        assertEquals(1, occurrences(backend, "this.nonQuadOfferedByMode[group.drawMode]++;"),
                "the offered increment has exactly one site");
        int drain = backend.indexOf("void drawPendingImmediate(Long onlyTarget)");
        assertTrue(drain >= 0, "the drain exists");
        String body = backend.substring(drain, Math.min(backend.length(), drain + 120000));
        int branch = body.indexOf("group.drawMode != org.lwjgl.opengl.GL11.GL_QUADS");
        int increment = body.indexOf("this.nonQuadOfferedByMode[group.drawMode]++;");
        int call = body.indexOf("facet$emitNonQuadGroup(group, mesh, prepared, push);");
        assertTrue(branch >= 0 && increment > branch && call > increment,
                "the count sits inside the non-quad branch, ahead of the one emitter call");
    }

    /**
     * Structural exception: the emitted increment sits after the emitter's own
     * {@code vkCmdDrawIndexed} issuance on a live frame command buffer, past the record-refusal
     * and delegation returns - all three seats need a live twin pipeline, batch ring and command
     * buffer. The delegation's drop half and the emitted column's zero-after-delegation property
     * are executed directly above.
     */
    @Test
    @DisplayName("structural: emitted counts only past the emitter's own draw, behind the refusal and delegation returns")
    void emittedCountsOnlyAfterTheEmittersOwnDraw() throws IOException {
        String backend = read(BACKEND);
        String emittedIncrement = "this.nonQuadEmittedByMode[group.drawMode]++;";
        assertEquals(1, occurrences(backend, emittedIncrement),
                "the emitted increment has exactly one site");
        int start = backend.indexOf("boolean facet$emitNonQuadGroup(");
        assertTrue(start >= 0, "the emitter exists");
        int end = backend.indexOf("return true;\n    }", start);
        String body = backend.substring(start, end);
        int refused = body.indexOf("this.batchDroppedDraws++;");
        int draw = body.indexOf("vkCmdDrawIndexed");
        int increment = body.indexOf(emittedIncrement);
        assertTrue(refused >= 0 && increment > refused,
                "a record refusal returns before the count: refused groups are not emitted");
        assertTrue(draw >= 0 && increment > draw,
                "the count follows the emitter's own draw issuance");
        assertTrue(body.indexOf("return facet$delegateNonQuadToDirect(group, mesh, prepared, push);") >= 0
                        && body.indexOf("return facet$delegateNonQuadToDirect(group, mesh, prepared, push);") < increment,
                "the direct-draw delegations return before the count: they are offered, not emitted");
    }

    // ---- helpers -------------------------------------------------------------

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
