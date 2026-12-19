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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next92 share contract for the vanilla fast path's per-offer state
 * array (fresh census on main 72d0931ed6, after the next76-next91 seats
 * landed). {@code Lane2ImmediateRecorder.facet$tryVanillaFastPath} built one
 * {@code VanillaLane2FastPath.StateSnapshot} per taken batch and paid a fresh
 * {@code int[18]} clone of the recorder's reused state scratch
 * ({@code facet$stateScratch}) at the construction, because the snapshot
 * outlives the scratch. The snapshot's matrices already resolved through the
 * recorder's {@code facet$reuseOrCopy} seats at the same construction; the
 * state array now resolves through the {@code int[]} form of that seat
 * ({@code lastFastPathState}).
 * <p>
 * The retention proof the share rests on: a snapshot's {@code state} is read
 * everywhere and written nowhere - its only consumers are
 * {@code facet$submitFastPathRow}, which passes it to
 * {@code prepareImmediate} (reads only; the one asynchronous reader behind
 * it, the pipeline prewarm, clones what it is handed) and arraycopies it into
 * the group's own state array - and the share seat never writes into an array
 * it has handed out: a changed state is copied into a new array and the
 * seat's reference is replaced. The execution tests below drive the
 * production reuse rule and a real {@code StateSnapshot} and pin exactly
 * those properties. One assertion is a source pin, and says so per
 * AGENTS.md: which resolution form the snapshot construction calls is a
 * wiring shape no device-free execution can observe (taking a fast-path
 * batch needs a live ring, pipeline and sink), so the shape itself is the
 * contract there. The pin is scoped to the {@code facet$tryVanillaFastPath}
 * body (declaration-bounded window), not the whole file.
 */
final class FastPathSnapshotStateShareContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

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

    private static int[] state(int seed) {
        int[] s = new int[18];
        for (int i = 0; i < s.length; i++) {
            s[i] = seed + i;
        }
        return s;
    }

    private static org.soutalab.facet.vulkan.lane2.VanillaLane2FastPath.StateSnapshot snapshot(int[] state) {
        return new org.soutalab.facet.vulkan.lane2.VanillaLane2FastPath.StateSnapshot(
                0L, state, 0, null,
                new float[16], new float[16], null, 0,
                null, null, null, null, null, null, 0L,
                null, null, false,
                false, 0.0f, 0.0f,
                0, 0, 0.0f, 0.0f, 0.0f, 0.0f,
                1.0f, 1.0f,
                0L, 0L, null, false);
    }

    @Test
    void anEqualStateSharesThePreviousSnapshotsArray() {
        int[] first = Lane2ImmediateRecorder.facet$reuseOrCopy(null, state(1));
        int[] second = Lane2ImmediateRecorder.facet$reuseOrCopy(first, state(1));
        assertSame(first, second,
                "an unchanged state must share the previous snapshot's array instead of cloning");
    }

    @Test
    void theSharedArrayIsACopyNeverTheStateScratch() {
        int[] scratch = state(2);
        int[] shared = Lane2ImmediateRecorder.facet$reuseOrCopy(null, scratch);
        assertNotSame(scratch, shared, "the share seat must not hand out the recorder's live scratch");
        scratch[0] = 999;
        assertArrayEquals(state(2), shared,
                "mutating the state scratch after handout must not move the shared snapshot array");
    }

    @Test
    void aChangedStateGetsAFreshArrayAndTheOldOneKeepsItsValues() {
        int[] first = Lane2ImmediateRecorder.facet$reuseOrCopy(null, state(3));
        int[] second = Lane2ImmediateRecorder.facet$reuseOrCopy(first, state(40));
        assertNotSame(first, second, "a changed state must not reuse the previous array");
        assertArrayEquals(state(3), first, "the earlier snapshot's array keeps its values");
        assertArrayEquals(state(40), second);
        assertSame(second, Lane2ImmediateRecorder.facet$reuseOrCopy(second, state(40)),
                "the fresh array becomes the shared one");
    }

    @Test
    void aSnapshotHoldsTheSharedArrayByReference() {
        int[] shared = Lane2ImmediateRecorder.facet$reuseOrCopy(null, state(7));
        org.soutalab.facet.vulkan.lane2.VanillaLane2FastPath.StateSnapshot snapshot = snapshot(shared);
        assertSame(shared, snapshot.state,
                "the snapshot keeps the array it is given; sharing is the caller's resolution");
        assertArrayEquals(state(7), snapshot.state);
    }

    @Test
    void theFastPathResolvesItsSnapshotStateThroughTheReuseSeat() throws IOException {
        // Source pin (shape contract, per this class's header), scoped to the
        // facet$tryVanillaFastPath body: the window ends at the next method
        // declaration, so a clone elsewhere in this large file cannot trip it
        // and removing the seat wiring here cannot hide behind one.
        String source = read(RECORDER);
        String body = source.substring(
                source.indexOf("private boolean facet$tryVanillaFastPath("),
                source.indexOf("private void facet$executeVanillaFastPath("));
        assertFalse(body.contains("state.clone()"),
                "the fast path must not clone the state scratch per offer anymore");
        assertTrue(body.contains(
                        "int[] snapshotState = facet$reuseOrCopy(this.lastFastPathState, state);"),
                "the snapshot state must resolve through the fast path's reuse seat");
        assertTrue(body.contains("stateKey, snapshotState, boundTexture, live,"),
                "the snapshot construction must receive the resolved shared state");
    }
}
