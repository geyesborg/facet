package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-10 seats 2 and 3 (F7-F12-CONNECT-2026-12-02): the executor entrance's state
 * queries answered a blanket 0 / 0.0f for every pname outside a small limit family,
 * and glGetError answered GL_NO_ERROR unconditionally - while the tracker behind
 * them records the state with GL's initial values in its fields. These tests pin
 * the repair: pnames the tracker holds answer from its own record (so an untouched
 * record answers the spec initial value, not an invented one), GL_DEPTH_FUNC among
 * them (the capture entrance answered it from the mirror while this one said 0),
 * and the error query reports a recorded error exactly once, the way GL's
 * read-and-clear requires the drain loops to terminate.
 */
class DirectGlStateTrackerAnswerContractTest {

    private static final int GL_DEPTH_FUNC = 0x0B74;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;

    private static DirectGlStateTracker freshTracker() {
        return new DirectGlRuntime().stateTracker;
    }

    @Test
    void untouchedRecordAnswersGlInitialValues() {
        DirectGlStateTracker tracker = freshTracker();
        assertEquals(0x0201, tracker.getInteger(GL_DEPTH_FUNC), "GL_DEPTH_FUNC starts at GL_LESS");
        assertEquals(1, tracker.getInteger(0x80C9), "GL_BLEND_SRC_RGB starts at GL_ONE");
        assertEquals(0, tracker.getInteger(0x80C8), "GL_BLEND_DST_RGB starts at GL_ZERO");
        assertEquals(1, tracker.getInteger(0x80CB), "GL_BLEND_SRC_ALPHA starts at GL_ONE");
        assertEquals(0, tracker.getInteger(0x80CA), "GL_BLEND_DST_ALPHA starts at GL_ZERO");
        assertEquals(0x8006, tracker.getInteger(0x8009), "GL_BLEND_EQUATION_RGB starts at GL_FUNC_ADD");
        assertEquals(0x8006, tracker.getInteger(0x883D), "GL_BLEND_EQUATION_ALPHA starts at GL_FUNC_ADD");
        assertEquals(0x0405, tracker.getInteger(0x0B45), "GL_CULL_FACE_MODE starts at GL_BACK");
        assertEquals(0x0901, tracker.getInteger(0x0B46), "GL_FRONT_FACE starts at GL_CCW");
        assertEquals(0x1B02, tracker.getInteger(0x0B40), "GL_POLYGON_MODE starts at GL_FILL");
        assertEquals(0x0207, tracker.getInteger(0x0B92), "GL_STENCIL_FUNC starts at GL_ALWAYS");
        assertEquals(0, tracker.getInteger(0x0B97), "GL_STENCIL_REF starts at 0");
        assertEquals(0xFFFFFFFF, tracker.getInteger(0x0B93), "GL_STENCIL_VALUE_MASK starts at all bits");
        assertEquals(0xFFFFFFFF, tracker.getInteger(0x0B98), "GL_STENCIL_WRITEMASK starts at all bits");
        assertEquals(0x1E00, tracker.getInteger(0x0B94), "GL_STENCIL_FAIL starts at GL_KEEP");
        assertEquals(0x1E00, tracker.getInteger(0x0B95), "GL_STENCIL_PASS_DEPTH_FAIL starts at GL_KEEP");
        assertEquals(0x1E00, tracker.getInteger(0x0B96), "GL_STENCIL_PASS_DEPTH_PASS starts at GL_KEEP");
        assertEquals(0x0207, tracker.getInteger(0x8800), "GL_STENCIL_BACK_FUNC starts at GL_ALWAYS");
        assertEquals(0, tracker.getInteger(0x8CA3), "GL_STENCIL_BACK_REF starts at 0");
        assertEquals(0xFFFFFFFF, tracker.getInteger(0x8CA4), "GL_STENCIL_BACK_VALUE_MASK starts at all bits");
        assertEquals(0xFFFFFFFF, tracker.getInteger(0x8CA5), "GL_STENCIL_BACK_WRITEMASK starts at all bits");
        assertEquals(0x1E00, tracker.getInteger(0x8801), "GL_STENCIL_BACK_FAIL starts at GL_KEEP");
        assertEquals(0x1E00, tracker.getInteger(0x8802), "GL_STENCIL_BACK_PASS_DEPTH_FAIL starts at GL_KEEP");
        assertEquals(0x1E00, tracker.getInteger(0x8803), "GL_STENCIL_BACK_PASS_DEPTH_PASS starts at GL_KEEP");
        assertEquals(0x1503, tracker.getInteger(0x0BF0), "GL_LOGIC_OP_MODE starts at GL_COPY");
        assertEquals(0, tracker.getInteger(0x0B91), "GL_STENCIL_CLEAR_VALUE starts at 0");
        assertEquals(1.0f, tracker.getFloat(0x0B73), "GL_DEPTH_CLEAR_VALUE starts at 1");
    }

    @Test
    void recordedStateMovesTheAnswers() {
        DirectGlStateTracker tracker = freshTracker();
        tracker.depthFunc(0x0207);
        assertEquals(0x0207, tracker.getInteger(GL_DEPTH_FUNC),
                "GL_DEPTH_FUNC answers the recorded func, closing the entrance divergence");
        tracker.blendFuncSeparate(0x0302, 0x0306, 0x0302, 0x0306);
        assertEquals(0x0302, tracker.getInteger(0x80C9));
        assertEquals(0x0306, tracker.getInteger(0x80C8));
        assertEquals(0x0302, tracker.getInteger(0x80CB));
        assertEquals(0x0306, tracker.getInteger(0x80CA));
        tracker.stencilFunc(0x0202, 3, 0x7F);
        assertEquals(0x0202, tracker.getInteger(0x0B92));
        assertEquals(3, tracker.getInteger(0x0B97));
        assertEquals(0x7F, tracker.getInteger(0x0B93));
        tracker.cullFace(0x0404);
        assertEquals(0x0404, tracker.getInteger(0x0B45));
        tracker.frontFace(0x0900);
        assertEquals(0x0900, tracker.getInteger(0x0B46));
        tracker.clearDepth(0.25);
        assertEquals(0.25f, tracker.getFloat(0x0B73));
        tracker.clearStencil(9);
        assertEquals(9, tracker.getInteger(0x0B91));
        tracker.logicOp(0x150A);
        assertEquals(0x150A, tracker.getInteger(0x0BF0));
    }

    @Test
    void pixelStoreAnswersItsRecordWithGlInitialFallback() {
        DirectGlStateTracker tracker = freshTracker();
        assertEquals(4, tracker.getInteger(0x0D05), "GL_PACK_ALIGNMENT starts at 4");
        assertEquals(4, tracker.getInteger(0x0CF5), "GL_UNPACK_ALIGNMENT starts at 4");
        assertEquals(0, tracker.getInteger(0x0CF2), "GL_UNPACK_ROW_LENGTH starts at 0");
        assertEquals(0, tracker.getInteger(0x0D02), "GL_PACK_ROW_LENGTH starts at 0");
        assertEquals(0, tracker.getInteger(0x806E), "GL_UNPACK_IMAGE_HEIGHT starts at 0");
        assertEquals(0, tracker.getInteger(0x806B), "GL_PACK_SKIP_IMAGES starts at 0");
        tracker.pixelStorei(0x0D05, 8);
        tracker.pixelStorei(0x0CF2, 64);
        assertEquals(8, tracker.getInteger(0x0D05), "the recorded pack alignment answers");
        assertEquals(64, tracker.getInteger(0x0CF2), "the recorded row length answers");
    }

    @Test
    void colorClearValueAnswersAsFourFloats() {
        DirectGlStateTracker tracker = freshTracker();
        tracker.clearColor(0.1f, 0.2f, 0.3f, 0.4f);
        FloatBuffer out = FloatBuffer.allocate(4);
        tracker.getFloat(0x0C22, out);
        assertEquals(0.1f, out.get(0));
        assertEquals(0.2f, out.get(1));
        assertEquals(0.3f, out.get(2));
        assertEquals(0.4f, out.get(3));
    }

    @Test
    void getErrorReportsTheRecordedErrorOnce() {
        DirectGlStateTracker tracker = freshTracker();
        assertEquals(0, tracker.getError(), "no recorded error: GL_NO_ERROR");
        tracker.recordError(GL_INVALID_ENUM);
        tracker.recordError(GL_INVALID_VALUE);
        assertEquals(GL_INVALID_ENUM, tracker.getError(),
                "the first recorded error is the one reported, as GL keeps it");
        assertEquals(0, tracker.getError(), "reporting consumes the error, so drain loops terminate");
    }

    @Test
    void executorRecordErrorReachesItsTracker() {
        DirectGlExecutor.EXECUTOR.getError();
        DirectGlExecutor.EXECUTOR.recordError(GL_INVALID_VALUE);
        assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
        assertEquals(0, DirectGlExecutor.EXECUTOR.getError());
    }

    @Test
    void indexedEnableKeepsItsIndexAndScalarBroadcasts() {
        // q-1164: glEnablei(GL_BLEND, 1) used to enable every buffer on the capture
        // route and answer false on the executor route.
        DirectGlStateTracker tracker = freshTracker();
        int blend = 0x0BE2;
        tracker.enablei(blend, 1);
        assertTrue(tracker.isEnabledIndexed(blend, 1));
        assertFalse(tracker.isEnabledIndexed(blend, 0), "index 1 must not move buffer 0");
        assertFalse(tracker.getBoolean(blend), "scalar query is the index-0 seat");
        assertEquals(1, tracker.getIntegerIndexed(blend, 1));
        assertEquals(0, tracker.getIntegerIndexed(blend, 0));
        tracker.enable(blend); // scalar broadcast: every index on
        assertTrue(tracker.isEnabledIndexed(blend, 2));
        tracker.disablei(blend, 0); // only buffer 0 off, broadcast survives elsewhere
        assertFalse(tracker.isEnabledIndexed(blend, 0));
        assertTrue(tracker.isEnabledIndexed(blend, 1));
        tracker.disable(blend);
        assertFalse(tracker.isEnabledIndexed(blend, 1));
    }
}
