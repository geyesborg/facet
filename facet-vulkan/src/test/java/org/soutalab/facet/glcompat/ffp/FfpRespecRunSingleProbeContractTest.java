package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLStateManager;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code onBufferRespecified} answers "is a respecification run in progress, and
 * how long is it" from one holder probe: the run's start frame, count and
 * last-respec frame live in a single {@code RespecState} per source, where the
 * packed-run table plus the separate frame-stamp table probed and wrote twice
 * per continuing respec. A stored count is only ever 1 (run start) or one more
 * than a stored count, so a count of 0 (or no holder) is exactly "no run",
 * which is also how a streaming source keeps its frame stamp in the holder.
 * These tests drive the production entry point - each respec first re-caches
 * derived data, because a respec with nothing derived returns before the run
 * bookkeeping - and pin the run, decay, restart, streaming, expiry and delete
 * verdicts the two-table form produced, for small, large and negative ids
 * alike (no dense-id assumption).
 */
class FfpRespecRunSingleProbeContractTest {

    private GLContextState ctx;
    private int savedInternalGlDepth;

    @BeforeEach
    void setUp() {
        FfpExtendedAttribs.reset();
        ctx = GLStateManager.ctx();
        savedInternalGlDepth = ctx.internalGlDepth;
        ctx.internalGlDepth = 0;
    }

    @AfterEach
    void tearDown() {
        ctx.internalGlDepth = savedInternalGlDepth;
        FfpExtendedAttribs.reset();
    }

    private void respec(int vboId) {
        FfpExtendedAttribs.putExtCacheEntryForTest(vboId);
        FfpExtendedAttribs.onBufferRespecified(ctx, vboId);
    }

    private static void advanceFrames(int frames) {
        for (int i = 0; i < frames; i++) {
            FfpExtendedAttribs.endFrame();
        }
    }

    @Test
    void runStartsContinuesAtDecayBoundaryThenDecaysAndRestarts() {
        int vbo = 9101;
        respec(vbo);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(vbo));
        respec(vbo);
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(vbo));

        // A gap of exactly RESPEC_DECAY_FRAMES still continues the run.
        advanceFrames(2);
        respec(vbo);
        assertEquals(3, FfpExtendedAttribs.respecCountForTest(vbo));

        // A longer gap decays it: the next respec starts a fresh run at 1.
        advanceFrames(3);
        respec(vbo);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(vbo));

        // Continuing slowly enough that the span outruns the count restarts too:
        // count 2 at span 2, then count would be 3 at span 4, which is > 3.
        advanceFrames(2);
        respec(vbo);
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(vbo));
        advanceFrames(2);
        respec(vbo);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(vbo));
        assertFalse(FfpExtendedAttribs.isStreamingForTest(vbo));
    }

    @Test
    void eightRespecsAcrossASpanMarkTheBufferStreamingAndClearTheRun() {
        int vbo = 9102;
        respec(vbo);
        for (int expected = 2; expected <= 7; expected++) {
            advanceFrames(1);
            respec(vbo);
            assertEquals(expected, FfpExtendedAttribs.respecCountForTest(vbo));
            assertFalse(FfpExtendedAttribs.isStreamingForTest(vbo));
        }
        // The eighth respec, at span 7, crosses MAX_RESPECS over MIN_STREAM_SPAN_FRAMES.
        advanceFrames(1);
        respec(vbo);
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(vbo));
        assertTrue(FfpExtendedAttribs.isStreamingForTest(vbo));

        // A streaming buffer's respecs only refresh its frame stamp; no run restarts.
        advanceFrames(1);
        respec(vbo);
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(vbo));
        assertTrue(FfpExtendedAttribs.isStreamingForTest(vbo));
    }

    @Test
    void noDerivedDataStartsNoRunAndBuffersStayIndependent() {
        int vbo = 9103;
        int other = 9104;
        FfpExtendedAttribs.onBufferRespecified(ctx, vbo);
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(vbo));
        FfpExtendedAttribs.onBufferRespecified(ctx, 0);
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(0));

        respec(vbo);
        respec(other);
        respec(vbo);
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(vbo));
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(other));
    }

    /** The pre-change two-probe logic, modelled per buffer. */
    private static final class Model {
        Integer count;
        int lastFrame;
        int runStart;
        boolean streaming;

        void respec(int frame) {
            if (streaming) {
                lastFrame = frame;
                return;
            }
            boolean sameRun = count != null && frame - lastFrame <= 2;
            if (!sameRun) {
                count = 1;
                runStart = frame;
                lastFrame = frame;
                return;
            }
            int respecs = count + 1;
            int span = frame - runStart;
            if (respecs >= 8 && span >= 4 && span <= respecs) {
                count = null;
                streaming = true;
                lastFrame = frame;
                return;
            }
            if (span > respecs) {
                count = 1;
                runStart = frame;
                lastFrame = frame;
                return;
            }
            count = respecs;
            lastFrame = frame;
        }
    }

    @Test
    void seededRandomRespecSequencesMatchTheTwoProbeModel() {
        int[] vbos = {9201, 9202, 9203, 9204};
        Map<Integer, Model> models = new HashMap<>();
        for (int vbo : vbos) {
            models.put(vbo, new Model());
        }
        Random random = new Random(0x5EED_0242L);
        int frame = 0;
        for (int step = 0; step < 2000; step++) {
            int advance = random.nextInt(4);
            advanceFrames(advance);
            frame += advance;
            int vbo = vbos[random.nextInt(vbos.length)];
            respec(vbo);
            Model model = models.get(vbo);
            model.respec(frame);
            assertEquals(model.count == null ? 0 : model.count,
                    FfpExtendedAttribs.respecCountForTest(vbo),
                    "step " + step + " vbo " + vbo);
        }
        for (int vbo : vbos) {
            // isStreaming also expires a verdict idle for over STREAM_EXPIRE_FRAMES;
            // the respec path itself never expires one, which the model mirrors.
            boolean expected = models.get(vbo).streaming
                    && frame - models.get(vbo).lastFrame <= 60;
            assertEquals(expected, FfpExtendedAttribs.isStreamingForTest(vbo), "vbo " + vbo);
        }
    }

    @Test
    void oneHolderTableCarriesTheWholeVerdict() throws Exception {
        Field states = FfpExtendedAttribs.class.getDeclaredField("respecStates");
        states.setAccessible(true);
        assertEquals(Int2ObjectOpenHashMap.class, states.get(null).getClass(),
                "respecStates must be the one primitive-keyed holder table");
        assertThrows(NoSuchFieldException.class,
                () -> FfpExtendedAttribs.class.getDeclaredField("respecRuns"),
                "the packed-run table must be gone, not probed beside the holder");
        assertThrows(NoSuchFieldException.class,
                () -> FfpExtendedAttribs.class.getDeclaredField("respecFrames"),
                "the frame-stamp table must be gone, not probed beside the holder");
    }

    @Test
    void largeAndNegativeIdsKeepIndependentRuns() {
        int large = 1_000_003;
        int negative = -7;
        respec(large);
        respec(negative);
        respec(large);
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(large));
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(negative));
        advanceFrames(3);
        respec(negative);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(negative),
                "a decayed run restarts at 1 whatever the id's magnitude");
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(large));
    }

    @Test
    void streamingExpiryAndDeleteDropTheHolder() {
        int vbo = 9105;
        respec(vbo);
        for (int i = 0; i < 7; i++) {
            advanceFrames(1);
            respec(vbo);
        }
        assertTrue(FfpExtendedAttribs.isStreamingForTest(vbo));
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(vbo));

        // Idle past STREAM_EXPIRE_FRAMES: the verdict expires and the next
        // respec starts a fresh run instead of reviving the streaming stamp.
        advanceFrames(61);
        assertFalse(FfpExtendedAttribs.isStreamingForTest(vbo));
        respec(vbo);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(vbo));
        respec(vbo);
        assertEquals(2, FfpExtendedAttribs.respecCountForTest(vbo));

        // Deleting the buffer drops the verdict with it; a reused id starts
        // from no run, not from the deleted buffer's count.
        FfpExtendedAttribs.onDeleteBuffer(ctx, vbo);
        assertEquals(0, FfpExtendedAttribs.respecCountForTest(vbo));
        respec(vbo);
        assertEquals(1, FfpExtendedAttribs.respecCountForTest(vbo));
    }
}
