package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What {@code Lane2ImmediateRecorder.celtium$packShadowSnapshotIdentity} actually guarantees,
 * pinned because its javadoc once claimed more: the mix is bijective (distinct draw identities
 * keep distinct snapshots) and its one fixed point is folded away (a snapshot never equals its
 * OWN draw identity) - but the mix's image is the whole long space, so a snapshot CAN equal
 * another target's real identity. The last test demonstrates that alias with a preimage of a
 * measured identityHashCode-range value, so whoever wires the (currently unwired) shadow cache
 * meets the documented requirement - force the snapshot identity into a range real identities
 * cannot occupy, or namespace it in the registry - instead of inheriting the fold as proof.
 */
class PackShadowSnapshotIdentityTest {

    private static final long MIX_XOR = 0x5A17CA5E57A70001L;
    private static final long MIX_MUL = 0x9E3779B97F4A7C15L;

    private static final long[] SAMPLES = {
            0L, 1L, -1L, 2L, 42L, 123456789L, -987654321L,
            0x512b5e2L, Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE - 1,
    };

    @Test
    void distinctDrawIdentitiesKeepDistinctSnapshots() {
        Set<Long> snapshots = new HashSet<>();
        for (long sample : SAMPLES) {
            snapshots.add(Lane2ImmediateRecorder.celtium$packShadowSnapshotIdentity(sample));
        }
        assertEquals(SAMPLES.length, snapshots.size());
    }

    @Test
    void aSnapshotNeverEqualsItsOwnDrawIdentity() {
        for (long sample : SAMPLES) {
            assertNotEquals(sample, Lane2ImmediateRecorder.celtium$packShadowSnapshotIdentity(sample));
        }
    }

    @Test
    void aSnapshotCanNameAnotherTargetsRealIdentity() {
        // The modular inverse of the (odd) multiplier, by Newton iteration over 2^64.
        long inverse = 1L;
        for (int i = 0; i < 6; i++) {
            inverse = inverse * (2L - MIX_MUL * inverse);
        }
        // A real identity as measured in the field (quoted in FramebufferMixin's census
        // comment), inside System.identityHashCode's non-negative 31-bit range.
        long realIdentity = 0x512b5e2L;
        assertTrue(realIdentity >= 0 && realIdentity < (1L << 31));
        long draw = (realIdentity * inverse) ^ MIX_XOR;
        assertNotEquals(realIdentity, draw, "the witness must be a different draw");
        assertEquals(realIdentity, (draw ^ MIX_XOR) * MIX_MUL, "the raw mix hits the target");
        assertEquals(realIdentity, Lane2ImmediateRecorder.celtium$packShadowSnapshotIdentity(draw),
                "so the snapshot of one draw names another target's real identity: "
                        + "the fixed-point fold is not a disjointness guarantee");
    }
}
