package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #955 regression: the title-screen panorama's skybox quads all baked under one and the
 * same modelview, so 384 rotated quads stacked at a single placement and saturated white.
 * <p>
 * Root cause: under the single-table cutover the {@code GlStateManager} mixin writes only
 * {@link RenderStateTable} and cancels the original bodies, so the backend's matrix methods -
 * the only writers of the recorder's {@code matricesDirty} flag - never run. The copy of the
 * mirrored matrices into {@code glProjection}/{@code glModelView} is gated on that flag, so it
 * froze at the first capture: non-identity (the rotation the capture happened to see) and
 * identical for every batch, exactly the measured {@code offerMvNonIdentity=1/1} with identical
 * baked bounds across all six faces. The fix carries the signal the cutover dropped: the table
 * bumps a modelview version on every modelview mutation (projection and texture already had
 * theirs), and the recorder's copy seats treat a moved version as staleness beside the flag.
 * <p>
 * These tests drive the real copy seats on a recorder shell - no device work is involved in
 * matrix capture, which is a pair of array copies.
 */
class PanoramaMatrixCaptureRegressionTest {

    /** The production wiring the whole question hangs on: the funnel delegates to the table. */
    @Test
    void productionFunnelDelegatesToTheSingleTable() {
        Lane2ImmediateState state = Lane2StateMirror.current().immediate();
        assertNotNull(state.table(),
                "the single-table cutover is in force: matrix writes land in RenderStateTable only, "
                        + "so the recorder can never rely on its own dirty flag alone");
    }

    /** A modelview mutation on the table moves the modelview version - the signal the fix consumes. */
    @Test
    void tableMutationsBumpTheirStackVersions() {
        RenderStateTable table = new RenderStateTable();
        long modelview = table.modelviewVersion();
        long projection = table.projectionVersion();
        table.translate(1.0f, 2.0f, 3.0f);
        assertTrue(table.modelviewVersion() > modelview,
                "a modelview-mode mutation bumps the modelview version");
        assertEquals(projection, table.projectionVersion(),
                "a modelview-mode mutation leaves the projection version alone");
        table.rotate(45.0f, 0.0f, 1.0f, 0.0f);
        assertTrue(table.modelviewVersion() > modelview + 1,
                "rotate bumps the modelview version too");
    }

    /**
     * The regression proper: after a first capture clears the dirty flag, a table-side rotation
     * must make the next capture pick up the new matrix. Before the fix nothing re-armed the
     * gate, so the second capture never happened and {@code glModelView} kept the frozen copy.
     */
    @Test
    void captureFollowsATableSideModelviewMutation() throws ReflectiveOperationException {
        RenderStateTable table = new RenderStateTable();
        Lane2ImmediateState state = new Lane2ImmediateState(
                NativeRasterState.current(), NativeTextureBindings.current(), table);
        Lane2ImmediateRecorder recorder = recorderShell(state);

        // First capture: the flag starts set, so the copy happens and the gate closes.
        invokeRefresh(recorder);
        float[] firstCopy = glModelView(recorder).clone();

        // The skybox's per-face rotation, written the way the single-table mixin writes it:
        // the table alone, no backend method, no dirty flag.
        table.rotate(90.0f, 0.0f, 1.0f, 0.0f);
        invokeRefresh(recorder);
        float[] secondCopy = glModelView(recorder);

        boolean moved = false;
        for (int i = 0; i < 16; i++) {
            if (firstCopy[i] != secondCopy[i]) {
                moved = true;
                break;
            }
        }
        assertTrue(moved,
                "a rotation written only to the single table must reach the next matrix capture "
                        + "(issue #955: the frozen copy baked every skybox quad identically)");
    }

    /** A quiet table must not force a re-copy: the dirty-gate optimization still holds. */
    @Test
    void quietTableDoesNotForceRecapture() throws ReflectiveOperationException {
        RenderStateTable table = new RenderStateTable();
        Lane2ImmediateState state = new Lane2ImmediateState(
                NativeRasterState.current(), NativeTextureBindings.current(), table);
        Lane2ImmediateRecorder recorder = recorderShell(state);

        invokeRefresh(recorder);
        // Poison the captured copies out from under the recorder: if the gate wrongly re-opens
        // on an unmoved table, the refresh below overwrites the poison with the stack top and
        // the test catches it.
        glModelView(recorder)[0] = 12345.0f;
        invokeRefresh(recorder);
        assertEquals(12345.0f, glModelView(recorder)[0],
                "no matrix mutation since the last capture means no re-copy");
    }

    /**
     * The font-run suppression primitive: stamping the copy as taken without copying suppresses
     * re-capture even when the table has since moved. The font-run submission relies on this to
     * draw a run under the matrices it was appended with, never the live ones.
     */
    @Test
    void stampedVersionsSuppressRecapture() throws ReflectiveOperationException {
        RenderStateTable table = new RenderStateTable();
        Lane2ImmediateState state = new Lane2ImmediateState(
                NativeRasterState.current(), NativeTextureBindings.current(), table);
        Lane2ImmediateRecorder recorder = recorderShell(state);

        invokeRefresh(recorder);
        table.translate(5.0f, 0.0f, 0.0f);
        // What the font-run submission does before offering the run: stamp the versions as seen
        // so the accept seats do not re-capture the live matrices over the run's own.
        invokeNoteMatrixCopyTaken(recorder);
        glModelView(recorder)[0] = 12345.0f;
        invokeRefresh(recorder);
        assertEquals(12345.0f, glModelView(recorder)[0],
                "a stamped copy is not re-taken even though the table moved - the font-run guarantee");
    }

    private static Lane2ImmediateRecorder recorderShell(Lane2ImmediateState state)
            throws ReflectiveOperationException {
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
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(context, frame, reports);
        setField(recorder, "immediateState", state);
        return recorder;
    }

    private static void invokeRefresh(Lane2ImmediateRecorder recorder) throws ReflectiveOperationException {
        Method method = Lane2ImmediateRecorder.class.getDeclaredMethod("facet$refreshMatricesIfDirty");
        method.setAccessible(true);
        method.invoke(recorder);
    }

    private static void invokeNoteMatrixCopyTaken(Lane2ImmediateRecorder recorder)
            throws ReflectiveOperationException {
        Method method = Lane2ImmediateRecorder.class.getDeclaredMethod("facet$noteMatrixCopyTaken");
        method.setAccessible(true);
        method.invoke(recorder);
    }

    private static float[] glModelView(Lane2ImmediateRecorder recorder) {
        return recorder.glModelView;
    }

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
}
