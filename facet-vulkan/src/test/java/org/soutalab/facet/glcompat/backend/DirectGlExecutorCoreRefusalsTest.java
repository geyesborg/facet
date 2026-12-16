package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason;

/**
 * #439: the GL 3.3 core entry points this executor used to answer with
 * {@code UnsupportedOperationException} - occlusion/timer queries, sync-object
 * queries, 1D/3D/layered framebuffer attachments, the pixel-pack-buffer readback
 * form, glIsVertexArray - crashed the mod that called them. Each now follows the
 * converter's own contract: served where a served seat exists behind the executor
 * (framebuffer controller, draw assembler), answered from the tracker's object
 * model where the family is modeled but not executed (queries, syncs), and
 * counted in the refusal census where an execution is refused. The census is
 * process-wide, so counts are read as deltas.
 */
final class DirectGlExecutorCoreRefusalsTest {

    private static final int GL_TEXTURE_1D = 0x0DE0;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;

    private static final int GL_SAMPLES_PASSED = 0x8914;
    private static final int GL_ANY_SAMPLES_PASSED = 0x8C2F;
    private static final int GL_TIME_ELAPSED = 0x88BF;
    private static final int GL_TIMESTAMP = 0x8E28;
    private static final int GL_QUERY_RESULT = 0x8866;
    private static final int GL_QUERY_RESULT_AVAILABLE = 0x8867;

    private static final int GL_OBJECT_TYPE = 0x9112;
    private static final int GL_SYNC_CONDITION = 0x9113;
    private static final int GL_SYNC_STATUS = 0x9114;
    private static final int GL_SYNC_FLAGS = 0x9115;
    private static final int GL_SYNC_FENCE = 0x9116;
    private static final int GL_SYNC_GPU_COMMANDS_COMPLETE = 0x9117;
    private static final int GL_SIGNALED = 0x9119;

    private static final int GL_POLYGON_OFFSET_FACTOR = 0x8038;
    private static final int GL_POLYGON_OFFSET_UNITS = 0x2A00;

    @Test
    void queryObjectsAreNamedAndDeletedWithoutThrowing() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long refusalsBefore = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);

        int single = executor.genQueries();
        IntBuffer ids = IntBuffer.allocate(3);
        executor.genQueries(ids);
        assertTrue(executor.isQuery(single));
        for (int i = 0; i < 3; i++) {
            assertTrue(executor.isQuery(ids.get(i)), "buffer-generated ids are live queries");
        }
        assertFalse(executor.isQuery(Integer.MAX_VALUE));

        executor.deleteQueries(single);
        assertFalse(executor.isQuery(single), "a deleted query is no longer a query");

        assertEquals(refusalsBefore, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE),
                "naming and deleting query objects is served, not refused");
    }

    @Test
    void queryExecutionIsACountedRefusalNotAThrow() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int occlusion = executor.genQueries();
        int timer = executor.genQueries();
        long before = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);

        assertDoesNotThrow(() -> {
            executor.beginQuery(GL_SAMPLES_PASSED, occlusion);
            executor.endQuery(GL_SAMPLES_PASSED);
            executor.queryCounter(timer, GL_TIMESTAMP);
        });
        assertEquals(before + 3, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE),
                "begin, end and counter each record the refusal to execute the query");
    }

    @Test
    void queryResultsAreAvailableAndShapedByTheRecordedTarget() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int occlusion = executor.genQueries();
        executor.beginQuery(GL_SAMPLES_PASSED, occlusion);
        executor.endQuery(GL_SAMPLES_PASSED);
        int anySamples = executor.genQueries();
        executor.beginQuery(GL_ANY_SAMPLES_PASSED, anySamples);
        executor.endQuery(GL_ANY_SAMPLES_PASSED);
        int timer = executor.genQueries();
        executor.queryCounter(timer, GL_TIMESTAMP);
        int elapsed = executor.genQueries();
        executor.beginQuery(GL_TIME_ELAPSED, elapsed);
        executor.endQuery(GL_TIME_ELAPSED);
        int neverBegun = executor.genQueries();

        // Availability never blocks: nothing is in flight for these objects, and a
        // caller spinning on GL_QUERY_RESULT_AVAILABLE must not hang.
        assertEquals(1, executor.getQueryObjecti(occlusion, GL_QUERY_RESULT_AVAILABLE));
        assertEquals(1, executor.getQueryObjecti(timer, GL_QUERY_RESULT_AVAILABLE));
        assertEquals(1, executor.getQueryObjecti(neverBegun, GL_QUERY_RESULT_AVAILABLE));

        // Samples-passed answers are the minimal positive value: the draws between
        // begin and end were really submitted, and zero would read as "invisible"
        // to a culling caller.
        assertEquals(1, executor.getQueryObjecti(occlusion, GL_QUERY_RESULT));
        assertEquals(1, executor.getQueryObjectui(anySamples, GL_QUERY_RESULT));
        IntBuffer out = IntBuffer.allocate(1);
        executor.getQueryObjectui(occlusion, GL_QUERY_RESULT, out);
        assertEquals(1, out.get(0));
        executor.getQueryObjecti(occlusion, GL_QUERY_RESULT, out);
        assertEquals(1, out.get(0));

        // Timer answers are zero, the no-measurement value.
        assertEquals(0L, executor.getQueryObjectui64(timer, GL_QUERY_RESULT));
        assertEquals(0L, executor.getQueryObjectui64(elapsed, GL_QUERY_RESULT));
        assertEquals(0, executor.getQueryObjecti(neverBegun, GL_QUERY_RESULT));
    }

    @Test
    void syncQueriesAnswerFromTheSyncModel() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long sync = executor.fenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        long refusalsBefore = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);

        IntBuffer length = IntBuffer.allocate(1);
        assertEquals(GL_SIGNALED, executor.getSynci(sync, GL_SYNC_STATUS, length),
                "waits on these fences report GL_ALREADY_SIGNALED, so status reads signaled");
        assertEquals(1, length.get(0), "one value was written");
        assertEquals(GL_SYNC_FENCE, executor.getSynci(sync, GL_OBJECT_TYPE, null));
        assertEquals(GL_SYNC_GPU_COMMANDS_COMPLETE, executor.getSynci(sync, GL_SYNC_CONDITION, null));
        assertEquals(0, executor.getSynci(sync, GL_SYNC_FLAGS, null));

        assertEquals(refusalsBefore, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE),
                "the sync family is modeled, so its queries are answers, not refusals");
    }

    @Test
    void framebufferTexture1D3DAndLayerAttachThroughTheController() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, 64, 32);

        int fbo1D = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fbo1D);
        assertDoesNotThrow(() -> executor.framebufferTexture1D(
                GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_1D, texture, 0));
        assertEquals(GL_FRAMEBUFFER_COMPLETE, executor.checkFramebufferStatus(GL_FRAMEBUFFER),
                "a 1D attachment lowers to the controller's texture attachment");

        int fbo3D = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fbo3D);
        assertDoesNotThrow(() -> executor.framebufferTexture3D(
                GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_3D, texture, 0, 0));
        assertEquals(GL_FRAMEBUFFER_COMPLETE, executor.checkFramebufferStatus(GL_FRAMEBUFFER));

        int fboLayer = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fboLayer);
        assertDoesNotThrow(() -> executor.framebufferTextureLayer(
                GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, texture, 0, 2));
        assertEquals(GL_FRAMEBUFFER_COMPLETE, executor.checkFramebufferStatus(GL_FRAMEBUFFER));
    }

    @Test
    void pixelPackBufferReadbackFormDoesNotThrow() {
        DirectGlExecutor executor = new DirectGlExecutor();
        assertDoesNotThrow(() -> executor.readPixels(0, 0, 4, 4, GL_RGBA, GL_UNSIGNED_BYTE, 0L),
                "the offset form delegates to the framebuffer controller like the pointer forms");
    }

    @Test
    void isVertexArrayAnswersFromTheAssemblerRecords() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int vao = executor.genVertexArrays();
        assertTrue(executor.isVertexArray(vao));
        assertFalse(executor.isVertexArray(Integer.MAX_VALUE));
        executor.deleteVertexArrays(vao);
        assertFalse(executor.isVertexArray(vao));
    }

    @Test
    void polygonOffsetClampIsCountedNotThrown() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long before = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);
        assertDoesNotThrow(() -> executor.polygonOffsetClamp(1.0f, 2.0f, 0.5f));
        assertEquals(before + 1, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE));
        assertEquals(1.0f, executor.getFloat(GL_POLYGON_OFFSET_FACTOR));
        assertEquals(2.0f, executor.getFloat(GL_POLYGON_OFFSET_UNITS));

        // Attrib-stack restore shape: a second clamp call must update factor/units again.
        assertDoesNotThrow(() -> executor.polygonOffsetClamp(-3.0f, 4.0f, 0.25f));
        assertEquals(before + 2, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE));
        assertEquals(-3.0f, executor.getFloat(GL_POLYGON_OFFSET_FACTOR));
        assertEquals(4.0f, executor.getFloat(GL_POLYGON_OFFSET_UNITS));
    }

    @Test
    void refusalSummaryCarriesTheUnsupportedFeatureKey() {
        assertTrue(DirectGlRefusalCensus.refusalSummary().contains("unsupported_feature="),
                "legs read the refusal family from the summary line");
    }
}
