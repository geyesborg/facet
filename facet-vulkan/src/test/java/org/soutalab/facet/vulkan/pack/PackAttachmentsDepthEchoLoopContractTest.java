/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The distinct-depthtex2 probe is a first-match loop, not a stream
 * pipeline: same ruling as the original {@code anyMatch} for every pass
 * list, including empty, hand-only, and echo-after-non-hand shapes.
 */
class PackAttachmentsDepthEchoLoopContractTest {

    private static OrderedPass hand(boolean echo) {
        return new OrderedPass.HandPass("hand", List.of(), List.of(), BarrierSpec.NONE, echo);
    }

    private static OrderedPass copy() {
        return new OrderedPass.DepthCopyPass("copy", "depthtex0", "depthtex1", BarrierSpec.NONE);
    }

    private static boolean streamOracle(List<OrderedPass> passes) {
        return passes.stream().anyMatch(
                p -> p instanceof OrderedPass.HandPass h && h.depthEchoToDepthtex1());
    }

    @Test
    void emptyAndNonHandPassesDoNotEcho() {
        assertFalse(PackAttachments.hasHandDepthEcho(List.of()));
        assertFalse(PackAttachments.hasHandDepthEcho(List.of(copy(), copy())));
        assertFalse(PackAttachments.hasHandDepthEcho(List.of(hand(false), copy())));
    }

    @Test
    void echoingHandPassAnywhereEchoes() {
        assertTrue(PackAttachments.hasHandDepthEcho(List.of(hand(true))));
        assertTrue(PackAttachments.hasHandDepthEcho(List.of(copy(), hand(false), hand(true))));
        assertTrue(PackAttachments.hasHandDepthEcho(List.of(hand(true), hand(false))));
    }

    @Test
    void matchesStreamOracleOnRandomizedPassLists() {
        Random random = new Random(328);
        for (int trial = 0; trial < 500; trial++) {
            List<OrderedPass> passes = new ArrayList<>();
            int count = random.nextInt(9);
            for (int i = 0; i < count; i++) {
                passes.add(switch (random.nextInt(3)) {
                    case 0 -> hand(true);
                    case 1 -> hand(false);
                    default -> copy();
                });
            }
            assertEquals(streamOracle(passes), PackAttachments.hasHandDepthEcho(passes),
                    "trial " + trial + " passes " + passes);
        }
    }

    @Test
    void nullPassElementStillRefused() {
        List<OrderedPass> passes = new ArrayList<>();
        passes.add(null);
        // instanceof on null is false in both shapes; a null list is not.
        assertFalse(PackAttachments.hasHandDepthEcho(passes));
        assertEquals(streamOracle(passes), PackAttachments.hasHandDepthEcho(passes));
    }
}
