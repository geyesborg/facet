package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.PackVertexRepack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The exclusive capture ring's contract (final-form Step 4): with the pack's
 * exclusive mode armed, a captured input's bytes are copied out of game memory
 * into the off-heap ring at the capture seat - no heap {@code byte[]} is built
 * there - and every payload fact the fixed path reads (format, draw mode, the
 * two matrices, the texture pair, and the PC-4 SoA facts: entityId,
 * renderedItemId, isPlayer, DrawConstants) is stamped beside them, so the
 * payload a window later asks for materializes from the ring with exactly the
 * values the legacy heap capture would have stored. The shadow supply sweep's
 * separation (PC-3) is the ledger's own, and the exclusive registration passes
 * the sweep flag through unchanged, so a sweep input registers shadow-only
 * exactly as the legacy capture registers it.
 */
class PackExclusiveCaptureRingTest {

    private static final int FORMAT_ID = 1;

    private static int stride() {
        var layout = GlVertexLayout.layout(FORMAT_ID);
        return layout == null ? 0 : layout.strideBytes();
    }

    /** Writes {@code vertices} vertices of a known byte pattern into native memory; the caller frees it. */
    private static long nativeVertices(int vertices) {
        int bytes = vertices * stride();
        long address = MemoryUtil.nmemAlloc(bytes);
        for (int i = 0; i < bytes; i++) {
            MemoryUtil.memPutByte(address + i, (byte) (i * 7 + 3));
        }
        return address;
    }

    private static byte[] expectedBytes(int vertices) {
        int bytes = vertices * stride();
        byte[] expected = new byte[bytes];
        for (int i = 0; i < bytes; i++) {
            expected[i] = (byte) (i * 7 + 3);
        }
        return expected;
    }

    private static float[] matrix(float seed) {
        float[] matrix = new float[16];
        for (int i = 0; i < 16; i++) {
            matrix[i] = seed + i;
        }
        return matrix;
    }

    @Test
    void ringCaptureMaterializesTheFullPayloadFromTheRing() {
        PackCaptureRing ring = new PackCaptureRing();
        Lane2CaptureSession session = new Lane2CaptureSession(42L);
        session.armExclusive(ring);
        assertTrue(session.exclusiveCapture());
        long source = nativeVertices(4);
        try {
            var constants = new PackVertexRepack.DrawConstants(
                    new float[]{0.25f, 0.5f, 0.75f, 1.0f}, new float[]{0.0f, 0.0f},
                    new float[]{1.0f, 1.0f});
            long id = session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, 4 * stride(), FORMAT_ID, 7, matrix(100.0f), matrix(200.0f),
                    111L, 222L, 17, 202, constants, true, 1234);
            assertEquals(1L, id);
            assertEquals(1, ring.entryCount(), "the input lives in the ring, not in a heap payload");
            assertEquals(4 * stride(), ring.byteSize());

            var input = session.ledger().inputs().get(0);
            assertEquals(4, input.vertexCount(), "the ledger's vertex count is derived from the ring span");
            assertFalse(input.shadowOnly());

            Lane2CaptureSession.Payload payload = session.payload(id);
            assertArrayEquals(expectedBytes(4), payload.vertices(),
                    "the materialized bytes are the bytes the seat copied out of game memory");
            assertEquals(FORMAT_ID, payload.formatId());
            assertEquals(7, payload.drawMode());
            assertArrayEquals(matrix(100.0f), payload.modelView());
            assertArrayEquals(matrix(200.0f), payload.projection());
            assertEquals(111L, payload.textureView());
            assertEquals(222L, payload.textureSampler());
            // PC-4: the SoA facts ride the ring entry, not a side table.
            assertEquals(17, payload.entityId());
            assertEquals(202, payload.blockEntityId());
            assertEquals(202, session.inputBlockEntityId(id));
            assertEquals(1234, payload.renderedItemId());
            assertTrue(payload.player());
            assertSame(constants, payload.constants());
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }

    @Test
    void payloadMaterializationIsMemoized() {
        PackCaptureRing ring = new PackCaptureRing();
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        session.armExclusive(ring);
        long source = nativeVertices(2);
        try {
            long id = session.captureExclusive(Lane2CaptureLedger.InputKind.OTHER, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, 2 * stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            var first = session.payload(id);
            assertSame(first, session.payload(id),
                    "the second read returns the materialized payload itself, not a second copy");
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }

    @Test
    void shadowSweepInputsRegisterShadowOnlyExactlyAsLegacy() {
        PackCaptureRing ring = new PackCaptureRing();
        Lane2CaptureSession session = new Lane2CaptureSession(2L);
        session.armExclusive(ring);
        long source = nativeVertices(1);
        try {
            session.beginShadowSupplySweep();
            long sweepId = session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            session.endShadowSupplySweep();
            long mainId = session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            assertEquals(1L, sweepId);
            assertEquals(2L, mainId);
            var sweepInput = session.ledger().inputs().get(0);
            var mainInput = session.ledger().inputs().get(1);
            // PC-3: the sweep flag passes through the exclusive registration
            // unchanged, so the sweep input's window is SHADOW ahead of every
            // kind classification and the main windows never see it.
            assertTrue(sweepInput.shadowOnly());
            assertEquals(Lane2CaptureLedger.Window.SHADOW, sweepInput.window());
            assertFalse(mainInput.shadowOnly());
            assertEquals(Lane2CaptureLedger.Window.ENTITIES, mainInput.window());
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }

    @Test
    void unarmedSessionRegistersNothingExclusive() {
        Lane2CaptureSession session = new Lane2CaptureSession(3L);
        assertFalse(session.exclusiveCapture());
        long source = nativeVertices(1);
        try {
            long id = session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            assertEquals(-1L, id, "an unarmed exclusive call is a seat bug, not a capture");
            assertEquals(0L, session.ledger().counters().captured(),
                    "nothing is registered: the seats branch on the armed state first");
        } finally {
            MemoryUtil.nmemFree(source);
        }
    }

    @Test
    void sealedSessionRefusesExclusiveCaptures() {
        PackCaptureRing ring = new PackCaptureRing();
        Lane2CaptureSession session = new Lane2CaptureSession(4L);
        session.armExclusive(ring);
        long source = nativeVertices(1);
        try {
            assertEquals(1L, session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1));
            session.seal();
            assertEquals(-1L, session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1));
            assertEquals(1L, session.ledger().counters().captureAfterSeal());
            assertEquals(1L, session.ledger().counters().captured());
            assertEquals(1, ring.entryCount(), "the refused capture stored nothing");
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }

    @Test
    void rearmingTheRingForANewSessionRestartsTheEntries() {
        PackCaptureRing ring = new PackCaptureRing();
        long source = nativeVertices(2);
        try {
            Lane2CaptureSession first = new Lane2CaptureSession(5L);
            first.armExclusive(ring);
            first.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, 2 * stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            assertEquals(1, ring.entryCount());

            Lane2CaptureSession second = new Lane2CaptureSession(6L);
            second.armExclusive(ring);
            assertEquals(0, ring.entryCount(),
                    "the coordinator reuses one ring across frames, so the arm resets it:"
                            + " the new session's id 1 must be ring entry 0");
            long id = second.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, false,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, 2 * stride(), FORMAT_ID, 7, matrix(0.0f), matrix(0.0f),
                    0L, 0L, 0, -1, PackVertexRepack.DrawConstants.NONE, false, -1);
            assertEquals(1L, id);
            assertArrayEquals(expectedBytes(2), second.payload(id).vertices());
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }
}
