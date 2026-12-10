package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A flush must not offer the open run past an older retained run for the same target
 * (audit-vulkan-core I1), executed against the real batch.
 * <p>
 * {@code FontBatch}'s own contract is that while a retained run waits for its target, later runs
 * for that target queue behind it, so glyphs cannot be drawn out of order. The original contract
 * pinned the queue discipline as source text; but the retention queue is CPU logic driven
 * entirely through the batch's own {@link FontBatch.RunSink} interface, so the scenario itself
 * is executable here: a sink that refuses retains the open run, and the flushes that follow are
 * observed for the exact ordering the contract exists for - the retained run is re-offered
 * first, a newer run for the same target is never offered past it while it waits, and once the
 * sink accepts, the older run submits before the newer one.
 */
class FontBatchRetainedOrderTest {

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static long longField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    private static FontBatch.FontRunState stateView() {
        return (FontBatch.FontRunState) Proxy.newProxyInstance(
                FontBatchRetainedOrderTest.class.getClassLoader(),
                new Class<?>[] {FontBatch.FontRunState.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "mainTarget":
                            return true;
                        case "targetIdentity":
                            return 7L;
                        case "texture2dEnabled":
                            return true;
                        case "boundTextureName":
                            return 3;
                        case "whiteTextureId":
                            return 1;
                        case "colorRed":
                        case "colorGreen":
                        case "colorBlue":
                        case "colorAlpha":
                            return 1.0f;
                        case "projection":
                        case "modelView":
                            float[] identity = new float[16];
                            identity[0] = identity[5] = identity[10] = identity[15] = 1.0f;
                            return identity;
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == long.class) return 0L;
                            if (type == int.class) return 0;
                            if (type == boolean.class) return false;
                            if (type == float.class) return 0.0f;
                            return null;
                    }
                });
    }

    /** Opens a run directly in the batch's pending state: {@code vertices} vertices of 24 bytes. */
    private static void openRun(FontBatch batch, int vertices, int texture) throws ReflectiveOperationException {
        java.lang.reflect.Method ensure = FontBatch.class.getDeclaredMethod(
                "facet$ensurePendingFontCapacity", int.class);
        ensure.setAccessible(true);
        ensure.invoke(batch, vertices * 24);
        setField(batch, "pendingStride", 24);
        setField(batch, "pendingFormatId", 5);
        setField(batch, "pendingDrawMode", 7); // GL_QUADS
        setField(batch, "pendingTexture", texture);
        setField(batch, "pendingKey", TestInstances.allocate(PipelineStateKey.class));
        setField(batch, "pendingAlphaRef", 0.0f);
        setField(batch, "pendingTargetIdentity", 7L);
        setField(batch, "pendingVertexCount", vertices);
        setField(batch, "pendingBytesUsed", vertices * 24);
        setField(batch, "pendingActive", true);
    }

    /** A sink whose accept/refuse answer the test controls, recording every submission. */
    private static final class ControllableSink implements FontBatch.RunSink {
        final List<FontBatch.Run> submissions = new ArrayList<>();
        boolean accepts = true;

        @Override
        public boolean submit(FontBatch.Run run) {
            if (this.accepts) {
                this.submissions.add(run);
            }
            return this.accepts;
        }
    }

    private static FontBatch batchWithSink(FontBatch.RunSink sink) throws ReflectiveOperationException {
        FontBatch batch = new FontBatch();
        batch.facet$setFontRunState(stateView());
        batch.facet$setFontRunSink(sink);
        return batch;
    }

    // ---- Execution tests ----------------------------------------------------------

    @Test
    void aRefusedRunIsRetainedAndReofferedBeforeTheNewerRun() throws ReflectiveOperationException {
        ControllableSink sink = new ControllableSink();
        FontBatch batch = batchWithSink(sink);

        // The first run is refused: it must be retained, not dropped.
        sink.accepts = false;
        openRun(batch, 4, 3);
        batch.facet$flushPendingFontBatch("intervening");
        assertTrue(sink.submissions.isEmpty(), "a refused run never reaches the sink");

        // A newer run opens for the same target while the older one waits.
        openRun(batch, 8, 4);
        sink.accepts = true;
        batch.facet$flushPendingFontBatch("intervening");

        assertEquals(2, sink.submissions.size(),
                "both runs submit once the sink accepts");
        assertEquals("retained", sink.submissions.get(0).how,
                "the older run submits first, from the retention queue");
        assertEquals(4, sink.submissions.get(0).vertexCount,
                "the first submission is the older run's vertices");
        assertEquals(8, sink.submissions.get(1).vertexCount,
                "the newer run submits after it - glyphs cannot be drawn out of order");
        assertEquals(1L, longField(batch, "retainedReofferedRuns"),
                "the re-offer is counted");
    }

    @Test
    void theNewerRunIsNeverOfferedPastAWaitingRetainedRun() throws ReflectiveOperationException {
        ControllableSink sink = new ControllableSink();
        FontBatch batch = batchWithSink(sink);

        sink.accepts = false;
        openRun(batch, 4, 3);
        batch.facet$flushPendingFontBatch("intervening");

        // The newer run opens while the sink still refuses everything. The retained head is
        // re-offered and refused again - and the newer run must not be offered past it.
        openRun(batch, 8, 4);
        batch.facet$flushPendingFontBatch("intervening");

        assertTrue(sink.submissions.isEmpty(),
                "nothing submits while the sink refuses");
        // Both runs are now queued; the sink accepts, and the order is still oldest first.
        sink.accepts = true;
        batch.facet$flushPendingFontBatch("intervening");
        assertEquals(2, sink.submissions.size(),
                "both queued runs submit in one flush once the target accepts");
        assertEquals(4, sink.submissions.get(0).vertexCount,
                "oldest first: the run that was retained first submits first");
        assertEquals(8, sink.submissions.get(1).vertexCount,
                "the run that queued behind it submits second");
    }

    @Test
    void aRunRetainedByReRefusalWaitsBehindItself() throws ReflectiveOperationException {
        ControllableSink sink = new ControllableSink();
        FontBatch batch = batchWithSink(sink);

        // Retain one run, then drive a flush with no open run at all: the re-offer of the
        // retained head is the only offer, and its refusal keeps it queued for the next flush.
        sink.accepts = false;
        openRun(batch, 4, 3);
        batch.facet$flushPendingFontBatch("intervening");
        batch.facet$flushPendingFontBatch("intervening");
        assertTrue(sink.submissions.isEmpty());

        sink.accepts = true;
        batch.facet$flushPendingFontBatch("intervening");
        assertEquals(1, sink.submissions.size(),
                "a flush with no open run still drains the retention queue");
        assertEquals("retained", sink.submissions.get(0).how);
        assertEquals(4, sink.submissions.get(0).vertexCount,
                "the retained run kept its vertices through the copy the retention paid");
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------------

    /**
     * Structural exception: the ordering is executed end to end above, but the shape invariant -
     * the retained check scanning the queue by target identity rather than by position or
     * texture - is a property of the check's form across every target mix, not of the
     * single-target scenario this harness drives. It remains a source pin.
     */
    @Test
    void theRetainedCheckReadsTheQueueByTargetIdentity() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java"));
        int start = source.indexOf("private boolean retainedFor(long targetIdentity) {");
        assertTrue(start >= 0, "cannot find retainedFor");
        String body = source.substring(start, Math.min(source.length(), start + 400));
        assertTrue(body.contains("for (RetainedRun retained : this.retained)"),
                "the check scans the retained queue");
        assertTrue(body.contains("retained.targetIdentity == targetIdentity"),
                "the check matches on target identity");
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
