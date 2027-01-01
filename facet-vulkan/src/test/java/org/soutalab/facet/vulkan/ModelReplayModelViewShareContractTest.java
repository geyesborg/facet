package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next91 share contract for the model replay's per-draw model view
 * (fresh census on main adad8bfb9, after the next76-next90 seats landed).
 * {@code ModelReplay} queued one {@link ImmediateGroup} per model draw and
 * paid a fresh {@code float[16]} clone of the replay's scratch model view at
 * both group-creation sites (the plain queue path and the model-instances
 * path), because a queued group keeps the array it is given while the
 * replay's scratch moves on. Both sites now resolve the model view through
 * the recorder's existing share seat
 * {@code Lane2ImmediateRecorder.facet$shareMatrix(values, false)} - the same
 * seat the immediate close path already uses for its group model views.
 * <p>
 * The retention proof the share rests on: a group's {@code modelView} is
 * read everywhere and written nowhere (the only assignments are the field
 * store in {@code ImmediateGroup}'s constructor), and the share seat never
 * writes into a snapshot it has handed out - a changed value is copied into
 * a new array and the seat's reference is replaced. The execution tests
 * below drive the production share seat on a real recorder and pin exactly
 * those properties. One assertion is a source pin, and says so per
 * AGENTS.md: which resolution form {@code ModelReplay} calls is a wiring
 * shape no device-free execution can observe (queueing a model group needs
 * a live mesh, pipeline and sink), so the shape itself is the contract
 * there.
 */
final class ModelReplayModelViewShareContractTest {

    private static final String MODEL_REPLAY =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }

    private static Lane2ImmediateRecorder recorder() {
        return new Lane2ImmediateRecorder(null, null, null);
    }

    private static float[] matrix(float seed) {
        float[] m = new float[16];
        for (int i = 0; i < m.length; i++) {
            m[i] = seed + i;
        }
        return m;
    }

    @Test
    void anEqualModelViewSharesThePreviousSnapshot() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] first = recorder.facet$shareMatrix(matrix(1.0f), false);
        float[] second = recorder.facet$shareMatrix(matrix(1.0f), false);
        assertSame(first, second,
                "an unchanged model view must share the previous snapshot instead of cloning");
    }

    @Test
    void theSharedSnapshotIsACopyNeverTheCallersScratch() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] scratch = matrix(2.0f);
        float[] shared = recorder.facet$shareMatrix(scratch, false);
        assertNotSame(scratch, shared, "the share seat must not hand out the caller's live scratch");
        scratch[0] = 999.0f;
        assertArrayEquals(matrix(2.0f), shared,
                "mutating the caller's scratch after handout must not move the shared snapshot");
    }

    @Test
    void aChangedModelViewGetsAFreshSnapshotAndTheOldOneKeepsItsValues() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] first = recorder.facet$shareMatrix(matrix(3.0f), false);
        float[] second = recorder.facet$shareMatrix(matrix(40.0f), false);
        assertNotSame(first, second, "a changed model view must be copied into a fresh snapshot");
        assertArrayEquals(matrix(3.0f), first,
                "the previously handed-out snapshot must keep its values for the group holding it");
        assertArrayEquals(matrix(40.0f), second);
        assertSame(second, recorder.facet$shareMatrix(matrix(40.0f), false),
                "the fresh snapshot becomes the shared one");
    }

    @Test
    void theProjectionAndModelViewSeatsDoNotCrossContaminate() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] modelView = recorder.facet$shareMatrix(matrix(5.0f), false);
        float[] projection = recorder.facet$shareMatrix(matrix(5.0f), true);
        assertNotSame(modelView, projection,
                "equal values on the two seats must still be separate snapshots");
        assertSame(modelView, recorder.facet$shareMatrix(matrix(5.0f), false));
        assertSame(projection, recorder.facet$shareMatrix(matrix(5.0f), true));
    }

    @Test
    void alternatingModelViewsStayResidentInTheRing() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] world = recorder.facet$shareMatrix(matrix(1.0f), false);
        float[] hand = recorder.facet$shareMatrix(matrix(50.0f), false);
        float[] sky = recorder.facet$shareMatrix(matrix(100.0f), false);
        float[] gui = recorder.facet$shareMatrix(matrix(150.0f), false);
        assertSame(world, recorder.facet$shareMatrix(matrix(1.0f), false),
                "an alternating set of four must not re-clone on every return");
        assertSame(hand, recorder.facet$shareMatrix(matrix(50.0f), false));
        assertSame(sky, recorder.facet$shareMatrix(matrix(100.0f), false));
        assertSame(gui, recorder.facet$shareMatrix(matrix(150.0f), false));
    }

    @Test
    void aFifthDistinctModelViewEvictsTheOldestWithoutMovingIt() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] oldest = recorder.facet$shareMatrix(matrix(1.0f), false);
        recorder.facet$shareMatrix(matrix(50.0f), false);
        recorder.facet$shareMatrix(matrix(100.0f), false);
        recorder.facet$shareMatrix(matrix(150.0f), false);
        recorder.facet$shareMatrix(matrix(200.0f), false);
        float[] again = recorder.facet$shareMatrix(matrix(1.0f), false);
        assertNotSame(oldest, again,
                "the fifth distinct matrix evicts the oldest slot, so it is copied afresh");
        assertArrayEquals(matrix(1.0f), oldest,
                "eviction must not move the snapshot a queued group still holds");
        assertArrayEquals(matrix(1.0f), again);
    }

    @Test
    void alternatingProjectionsStayResidentAndOffTheModelViewSeat() {
        Lane2ImmediateRecorder recorder = recorder();
        float[] world = recorder.facet$shareMatrix(matrix(1.0f), true);
        float[] gui = recorder.facet$shareMatrix(matrix(50.0f), true);
        assertSame(world, recorder.facet$shareMatrix(matrix(1.0f), true),
                "alternating projections must share through the ring, not re-clone");
        assertSame(gui, recorder.facet$shareMatrix(matrix(50.0f), true));
        assertNotSame(world, recorder.facet$shareMatrix(matrix(1.0f), false),
                "the model-view seat must not hand out a projection snapshot");
    }

    @Test
    void modelReplayResolvesItsGroupModelViewsThroughTheShareSeat() throws IOException {
        // Source pin (shape contract, per this class's header): both
        // group-creation sites in ModelReplay resolve the model view through
        // facet$shareMatrix(..., false), and no per-draw clone remains at
        // either of those two sites. The no-clone check is scoped to the two
        // group-creation method bodies, not the whole file: the capture seat
        // in facet$captureModelInput is a different contract - its
        // Lane2CaptureSession.Payload is retained in the session's payload
        // list, so it must keep its own copy of the scratch matrices, and
        // that clone is pinned present below so the scoping cannot be read
        // as licence to remove it. (Fix recorded on PR #2135: the original
        // file-wide pin failed on exactly that capture clone, at the
        // facet$captureModelInput Payload construction, while both group
        // sites already resolved through the share seat.)
        String source = read(MODEL_REPLAY);
        // Window bounds are the method declarations, not the bare names:
        // both methods are also called from earlier in the file.
        String enqueueBody = source.substring(
                source.indexOf("boolean facet$enqueueModelMesh("),
                source.indexOf("boolean facet$appendModelInstance("));
        String instancesBody = source.substring(
                source.indexOf("boolean facet$appendModelInstance("),
                source.indexOf("private boolean facet$tryModelReplayFastPath("));
        assertFalse(enqueueBody.contains("modelView.clone()"),
                "the queue path must not clone the model view per draw anymore");
        assertFalse(instancesBody.contains("modelView.clone()"),
                "the model-instances path must not clone the model view per draw anymore");
        org.junit.jupiter.api.Assertions.assertTrue(
                enqueueBody.contains("modelView = b.facet$shareMatrix(modelView, false);"),
                "the queue path must resolve its model view through the share seat");
        org.junit.jupiter.api.Assertions.assertTrue(
                instancesBody.contains("b.facet$shareMatrix(modelView, false), VulkanImmediateFormats.ITEM,"),
                "the model-instances path must resolve its model view through the share seat");
        org.junit.jupiter.api.Assertions.assertTrue(
                source.contains("modelView.clone(), projection.clone(),"),
                "the capture seat must keep cloning into its retained Payload");
    }
}
