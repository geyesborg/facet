package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

/**
 * Perf seat 128 under #1822: {@code forwardMaxLevel} /
 * {@code forwardBaseLevel} probed the texture's int ledger twice on every
 * recorded level - {@code containsKey}, then {@code get} - on each
 * MAX/BASE {@code texParameteri} and again at every sink-texture
 * (re)creation. The get-first shape perf seats 125/127 used keeps the one
 * distinction that matters with one probe on a recorded non-zero level:
 * the ledger's default return is 0, so only a 0 answer needs
 * {@code containsKey} to tell a recorded 0 (which forwards) from absent
 * (which forwards nothing). These tests pin the forwards that must not
 * move, through the executor and the recording sink.
 */
class DirectGlLevelForwardSingleProbeContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_TEXTURE_BASE_LEVEL = 0x813C;
    private static final int GL_TEXTURE_MAX_LEVEL = 0x813D;

    private static ByteBuffer directBytes(int length) {
        return ByteBuffer.allocateDirect(length).order(ByteOrder.nativeOrder());
    }

    /** An executor whose bound 2D texture already has its sink texture. */
    private static DirectGlExecutor executorWithCreatedTexture(
            DirectGlExecutorTest.FakeSink sink, int[] textureOut) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 8, 8, 0, GL_RGBA,
                GL_UNSIGNED_BYTE, directBytes(8 * 8 * 4));
        textureOut[0] = texture;
        return executor;
    }

    private static long onlySinkId(DirectGlExecutorTest.FakeSink sink) {
        assertEquals(1, sink.textureSizes.size(), "one sink texture");
        return sink.textureSizes.keySet().iterator().next();
    }

    @Test
    void absentLevelsForwardNothingAtCreation() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        executorWithCreatedTexture(sink, new int[1]);
        assertTrue(sink.textureMaxLevels.isEmpty(),
                "no recorded MAX_LEVEL forwards nothing");
        assertTrue(sink.textureBaseLevels.isEmpty(),
                "no recorded BASE_LEVEL forwards nothing");
    }

    @Test
    void recordedLevelsForwardVerbatimIncludingZeroAndNegative() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        int[] texture = new int[1];
        DirectGlExecutor executor = executorWithCreatedTexture(sink, texture);
        long sinkId = onlySinkId(sink);

        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 3);
        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 2);
        assertEquals(3, sink.textureMaxLevels.get(sinkId), "recorded max forwards");
        assertEquals(2, sink.textureBaseLevels.get(sinkId), "recorded base forwards");

        // A recorded 0 is not absent: it forwards, capping the sampler at
        // the base level / reading from level 0. A get-only shape that
        // treated the 0 answer as absent would drop both of these.
        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
        assertEquals(0, sink.textureMaxLevels.get(sinkId), "recorded max 0 forwards");
        assertEquals(0, sink.textureBaseLevels.get(sinkId), "recorded base 0 forwards");

        // The ledger records what the guest set verbatim, so a negative
        // level forwards verbatim too, on both spellings.
        executor.textureParameteri(texture[0], GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, -1);
        executor.textureParameteri(texture[0], GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, -1);
        assertEquals(-1, sink.textureMaxLevels.get(sinkId), "recorded max -1 forwards");
        assertEquals(-1, sink.textureBaseLevels.get(sinkId), "recorded base -1 forwards");
    }

    @Test
    void levelsRecordedBeforeCreationForwardAtCreation() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        // Recorded 0 before the sink texture exists: creation must still
        // forward it, where an absent level (previous test) forwards
        // nothing - the distinction the zero-answer containsKey keeps.
        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
        executor.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 1);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 8, 8, 0, GL_RGBA,
                GL_UNSIGNED_BYTE, directBytes(8 * 8 * 4));
        long sinkId = onlySinkId(sink);
        assertEquals(0, sink.textureMaxLevels.get(sinkId),
                "a MAX_LEVEL 0 recorded before creation forwards at creation");
        assertEquals(1, sink.textureBaseLevels.get(sinkId),
                "a BASE_LEVEL recorded before creation forwards at creation");
    }
}
