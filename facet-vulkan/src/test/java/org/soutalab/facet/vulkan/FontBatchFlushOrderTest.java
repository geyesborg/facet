package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build-and-close placement behind audit-vulkan-core I2, executed against the real flush.
 * <p>
 * {@code facet$flushPendingFontBatch} offers the retained runs before the open one, and offering
 * submits through the sink, whose own entry flush re-enters this method (the leg-5 recursion
 * path). The original contract pinned the ordering as source text because "the failure needs a
 * re-entering sink to reproduce at runtime" - but a re-entering sink is exactly what a test can
 * build: the sink is the batch's own {@link FontBatch.RunSink} interface, and a run can be
 * opened directly in the batch's pending state. These tests drive real flushes with a sink
 * that re-enters the flush mid-submission and observe the ordering the contract exists for:
 * the open run is built, deactivated and zeroed before any offer, so the nested flush finds
 * nothing to re-offer and the run is submitted exactly once.
 */
class FontBatchFlushOrderTest {

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static long longField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    private static boolean booleanField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getBoolean(target);
    }

    private static FontBatch.FontRunState stateView() {
        return (FontBatch.FontRunState) Proxy.newProxyInstance(
                FontBatchFlushOrderTest.class.getClassLoader(),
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

    /** Opens a run directly in the batch's pending state: 4 vertices of 24 bytes on target 7. */
    private static void openRun(FontBatch batch) throws ReflectiveOperationException {
        java.lang.reflect.Method ensure = FontBatch.class.getDeclaredMethod(
                "facet$ensurePendingFontCapacity", int.class);
        ensure.setAccessible(true);
        ensure.invoke(batch, 96);
        setField(batch, "pendingStride", 24);
        setField(batch, "pendingFormatId", 5);
        setField(batch, "pendingDrawMode", 7); // GL_QUADS
        setField(batch, "pendingTexture", 3);
        setField(batch, "pendingKey", TestInstances.allocate(PipelineStateKey.class));
        setField(batch, "pendingAlphaRef", 0.0f);
        setField(batch, "pendingTargetIdentity", 7L);
        setField(batch, "pendingVertexCount", 4);
        setField(batch, "pendingBytesUsed", 96);
        setField(batch, "pendingActive", true);
    }

    private static FontBatch batchWithSink(FontBatch.RunSink sink) throws ReflectiveOperationException {
        FontBatch batch = new FontBatch();
        batch.facet$setFontRunState(stateView());
        batch.facet$setFontRunSink(sink);
        return batch;
    }

    // ---- Execution tests ----------------------------------------------------------

    @Test
    void theOpenRunIsClosedBeforeItIsOffered() throws ReflectiveOperationException {
        // The ordering the contract exists for, observed from inside the submission itself:
        // by the time the sink sees the run, the batch's pending state is already closed.
        FontBatch batch = batchWithSink(run -> true);
        List<FontBatch.Run> submissions = new ArrayList<>();
        boolean[] activeAtSubmit = {true};
        int[] vertexCountAtSubmit = {-1};
        FontBatch.RunSink capturing = run -> {
            submissions.add(run);
            try {
                activeAtSubmit[0] = booleanField(batch, "pendingActive");
                vertexCountAtSubmit[0] = (int) field(batch, "pendingVertexCount");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            return true;
        };
        batch.facet$setFontRunSink(capturing);
        openRun(batch);

        batch.facet$flushPendingFontBatch("intervening");

        assertEquals(1, submissions.size(), "the open run is offered exactly once");
        assertEquals(4, submissions.get(0).vertexCount, "the run carries the open run's vertices");
        assertFalse(activeAtSubmit[0],
                "inside the submission the pending run is already closed -"
                        + " a nested flush at this point cannot find it active");
        assertEquals(0, vertexCountAtSubmit[0],
                "the pending counters are zeroed before the offer");
    }

    @Test
    void aReenteringSinkCannotDoubleOfferTheOpenRun() throws ReflectiveOperationException {
        List<FontBatch.Run> submissions = new ArrayList<>();
        FontBatch batch = batchWithSink(null);
        FontBatch.RunSink reentering = new FontBatch.RunSink() {
            @Override
            public boolean submit(FontBatch.Run run) {
                submissions.add(run);
                // The leg-5 recursion path: the submission's own entry flush re-enters the flush.
                batch.facet$flushPendingFontBatch("intervening");
                return true;
            }
        };
        batch.facet$setFontRunSink(reentering);
        openRun(batch);

        PrintStream saved = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured));
        try {
            batch.facet$flushPendingFontBatch("intervening");
        } finally {
            System.setOut(saved);
        }

        assertEquals(1, submissions.size(),
                "the nested flush finds the run already closed, so it is never offered twice");
        assertEquals(1L, longField(batch, "flushReentriesSuppressed"),
                "the re-entrancy is counted");
        assertTrue(captured.toString().contains("FACET_FONT_FLUSH_REENTRY suppressed how=intervening"),
                "the suppression names itself: " + captured);
    }

    @Test
    void flushClassifiesItsCallsBeforeAnyEarlyReturn() throws ReflectiveOperationException {
        FontBatch batch = batchWithSink(run -> true);
        // No run open, nothing retained: the flush still counts the call by kind.
        batch.facet$flushPendingFontBatch("intervening");
        batch.facet$flushPendingFontBatch("boundary");
        batch.facet$flushPendingFontBatch("state-change");
        assertEquals(1L, longField(batch, "flushCallsIntervening"));
        assertEquals(1L, longField(batch, "flushCallsBoundary"));
        assertEquals(1L, longField(batch, "flushCallsStateChange"));

        openRun(batch);
        batch.facet$flushPendingFontBatch("intervening");
        assertEquals(2L, longField(batch, "flushCallsIntervening"),
                "the call count includes flushes that held a run");
        assertEquals(1L, longField(batch, "flushedIntervening"),
                "the classified count moves only when a run was actually open");
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------------

    /**
     * Structural exception: the ordering pin above executes the flush end to end, but the
     * single-close-site invariant ({@code pendingActive = false} appearing exactly once in the
     * flush body) is a property of the method's shape rather than of one execution - a second
     * close site could sit on a branch this harness never drives. It remains a source pin.
     */
    @Test
    void theFlushBodyClosesTheRunExactlyOnce() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FontBatch.java"));
        int method = source.indexOf("public void facet$flushPendingFontBatch");
        assertTrue(method >= 0, "the flush body is present");
        int end = source.indexOf("private boolean offer(", method);
        assertTrue(end > method, "the offer helper follows the flush body");
        String body = source.substring(method, end);
        int count = 0;
        for (int at = body.indexOf("this.pendingActive = false;"); at >= 0;
                at = body.indexOf("this.pendingActive = false;", at + 1)) {
            count++;
        }
        assertEquals(1, count, "one close site in the flush body; the append path owns reopening");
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
