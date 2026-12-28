package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 69 under #1822: {@code DirectGlStateTracker.pixelStoreAnswer} - the
 * glGet answer seat for the pixel-store family, reached from the scalar
 * {@code getInteger} and, through it, the buffer and indexed forms - probed its
 * primitive ledger twice on every recorded hit ({@code containsKey} then
 * {@code get}), while the upload readers of the same ledger
 * ({@code DirectGlResourceStore.unpackRows} / {@code unpackVolume}) already
 * answer with one {@code getOrDefault} probe. The answer seat now does the
 * same: the question is "the recorded value, or GL's initial where never
 * set", so a recorded value equal to the initial answers the same either way.
 *
 * <p>What must not move: the alignments' initial 4 where nothing was recorded,
 * a valid recorded value shadowing that initial, every other family pname's
 * initial 0, and a pname outside the family never answering from this ledger
 * even when {@code pixelStorei} recorded it. Illegal values are refused with
 * GL_INVALID_VALUE and leave the previously recorded value in place - the
 * ledger's Integer.MIN_VALUE sentinel included, which is why absence can be
 * told by that one answer.
 */
class DirectGlPixelStoreAnswerSingleProbeContractTest {

    // The sixteen family pnames pixelStoreAnswer owns: the UNPACK row and the
    // PACK row, alignments included.
    private static final int[] FAMILY = {
            0x0CF0, 0x0CF1, 0x0CF2, 0x0CF3, 0x0CF4, 0x0CF5, 0x806D, 0x806E,
            0x0D00, 0x0D01, 0x0D02, 0x0D03, 0x0D04, 0x0D05, 0x806B, 0x806C
    };
    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_UNPACK_ROW_LENGTH = 0x0CF2;
    private static final int GL_DEPTH_FUNC = 0x0B74;
    private static final int GL_LESS = 0x0201;
    private static final int GL_INVALID_VALUE = 0x0501;

    private static int initialOf(int pname) {
        return pname == GL_UNPACK_ALIGNMENT || pname == GL_PACK_ALIGNMENT ? 4 : 0;
    }

    @Test
    void absentFamilyAnswersGlInitials() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        for (int pname : FAMILY) {
            assertEquals(initialOf(pname), tracker.getInteger(pname),
                    "absent pname 0x" + Integer.toHexString(pname));
        }
    }

    @Test
    void recordedValuesShadowTheInitialAndIllegalValuesAreRefused() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;

        // A valid recorded alignment shadows the initial 4.
        tracker.pixelStorei(GL_PACK_ALIGNMENT, 8);
        assertEquals(8, tracker.getInteger(GL_PACK_ALIGNMENT));
        // The neighbouring alignment was never recorded and still answers 4.
        assertEquals(4, tracker.getInteger(GL_UNPACK_ALIGNMENT));

        // A recorded value equal to the initial answers that value, and a
        // later overwrite to another value still wins over it.
        tracker.pixelStorei(GL_UNPACK_ALIGNMENT, 4);
        assertEquals(4, tracker.getInteger(GL_UNPACK_ALIGNMENT));
        tracker.pixelStorei(GL_UNPACK_ALIGNMENT, 1);
        assertEquals(1, tracker.getInteger(GL_UNPACK_ALIGNMENT));

        // Illegal values are GL_INVALID_VALUE and leave the earlier value stored.
        tracker.pixelStorei(GL_PACK_ALIGNMENT, 0);
        assertEquals(GL_INVALID_VALUE, tracker.getError());
        assertEquals(8, tracker.getInteger(GL_PACK_ALIGNMENT));
        tracker.pixelStorei(GL_UNPACK_ROW_LENGTH, 64);
        assertEquals(64, tracker.getInteger(GL_UNPACK_ROW_LENGTH));
        tracker.pixelStorei(GL_UNPACK_ROW_LENGTH, -7);
        assertEquals(GL_INVALID_VALUE, tracker.getError());
        assertEquals(64, tracker.getInteger(GL_UNPACK_ROW_LENGTH));
        tracker.pixelStorei(0x0CF0, 2); // GL_UNPACK_SWAP_BYTES
        assertEquals(0, tracker.getError());
        assertEquals(1, tracker.getInteger(0x0CF0), "boolean pixel-store values normalize nonzero to 1");

        // The ledger's sentinel default is itself illegal for every family
        // pname: refused whole, earlier recorded values stay in place, and
        // an absent pname still answers GL's initial, not the sentinel.
        tracker.pixelStorei(GL_UNPACK_ROW_LENGTH, Integer.MIN_VALUE);
        assertEquals(GL_INVALID_VALUE, tracker.getError());
        assertEquals(64, tracker.getInteger(GL_UNPACK_ROW_LENGTH));
        tracker.pixelStorei(GL_PACK_ALIGNMENT, Integer.MIN_VALUE);
        assertEquals(GL_INVALID_VALUE, tracker.getError());
        assertEquals(8, tracker.getInteger(GL_PACK_ALIGNMENT));
    }

    @Test
    void nonFamilyPnameNeverAnswersFromTheLedger() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        // pixelStorei records whatever it is handed; the answer seat must
        // still refuse a pname outside the family and let the tracker's own
        // depth-func record answer instead.
        tracker.pixelStorei(GL_DEPTH_FUNC, 999);
        assertEquals(GL_LESS, tracker.getInteger(GL_DEPTH_FUNC));
    }

    @Test
    void bufferFormAnswersThroughTheSameSeat() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.pixelStorei(GL_PACK_ALIGNMENT, 8);
        IntBuffer params = IntBuffer.allocate(1);
        tracker.getInteger(GL_PACK_ALIGNMENT, params);
        assertEquals(8, params.get(0));
        IntBuffer absent = IntBuffer.allocate(1);
        tracker.getInteger(GL_UNPACK_ALIGNMENT, absent);
        assertEquals(4, absent.get(0));
    }
}
