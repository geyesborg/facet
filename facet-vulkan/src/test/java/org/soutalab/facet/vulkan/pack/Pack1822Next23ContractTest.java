package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contracts for the #1822 next23 seat: the frame-invariant destination /
 * output name sets that {@code PackFrameExecutor} used to rebuild with
 * {@code List.of(...)} on every invocation - the depth snapshot destinations
 * passed to {@code PackAttachments.copyReadToWrites} (DepthCopyPass seat) and
 * the depth-echo output set passed to {@code PackAttachments.activeTargets}
 * (HandPass seat) - are now the shared constants
 * {@link PackFrameExecutor#DEPTHTEX1_AND_DEPTHTEX2} and
 * {@link PackFrameExecutor#DEPTHTEX1_ONLY}.
 *
 * <p>Sharing one instance is semantics-preserving only because both callees
 * treat these lists as read-only (iteration, {@code size}, {@code contains},
 * {@code isEmpty}); neither mutates them. The constants are judged here by
 * value, order, identity across accesses, and immutability: a caller that
 * could mutate a shared constant would corrupt every later frame, so the
 * immutability assertions are the load-bearing half of this contract.
 */
class Pack1822Next23ContractTest {

    @Test
    void depthSnapshotDestinationsKeepContentAndOrder() {
        assertEquals(List.of("depthtex1", "depthtex2"),
                PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2);
        assertEquals(2, PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2.size());
        assertEquals("depthtex1", PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2.get(0));
        assertEquals("depthtex2", PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2.get(1));
    }

    @Test
    void depthEchoOutputsKeepContent() {
        assertEquals(List.of("depthtex1"), PackFrameExecutor.DEPTHTEX1_ONLY);
        assertEquals(1, PackFrameExecutor.DEPTHTEX1_ONLY.size());
        assertEquals("depthtex1", PackFrameExecutor.DEPTHTEX1_ONLY.get(0));
    }

    @Test
    void constantsAreSingleSharedImmutableInstances() {
        // One instance, not a per-call rebuild: repeated reads hand back the
        // same object, and List.copyOf (which copies mutable lists) passes
        // each constant through unchanged.
        assertSame(PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2,
                PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2);
        assertSame(PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2,
                List.copyOf(PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2));
        assertSame(PackFrameExecutor.DEPTHTEX1_ONLY,
                List.copyOf(PackFrameExecutor.DEPTHTEX1_ONLY));
        assertThrows(UnsupportedOperationException.class,
                () -> PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2.add("depthtex0"));
        assertThrows(UnsupportedOperationException.class,
                () -> PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> PackFrameExecutor.DEPTHTEX1_ONLY.clear());
        // The rejected mutations left both constants untouched.
        assertEquals(List.of("depthtex1", "depthtex2"),
                PackFrameExecutor.DEPTHTEX1_AND_DEPTHTEX2);
        assertEquals(List.of("depthtex1"), PackFrameExecutor.DEPTHTEX1_ONLY);
    }
}
