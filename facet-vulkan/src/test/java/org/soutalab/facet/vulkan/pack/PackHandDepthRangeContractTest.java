package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Under a shader pack the first-person hand is depth tested against the world, so its
 * depth range must be the one {@code MC_HAND_DEPTH} promises. With the full range, grass
 * and blocks nearer to the eye than the arm were drawn over it.
 */
class PackHandDepthRangeContractTest {

    private static final float NEAR = 0.05f;
    private static final float FAR = 512.0f;

    private static Lane2CaptureLedger.Input input(Lane2CaptureLedger.InputKind kind, boolean translucent) {
        return new Lane2CaptureLedger.Input(1L, kind, translucent, true, 0, 4, 0, 0, true,
                Lane2CaptureLedger.SkySubStage.NONE, false);
    }

    /** OpenGL normalised depth of a point this many blocks in front of the eye. */
    private static float ndc(float distance) {
        return (FAR + NEAR - 2.0f * FAR * NEAR / distance) / (FAR - NEAR);
    }

    /** The depth stored for an input's point, through its own viewport range. */
    private static float stored(Lane2CaptureLedger.Input input, float distance) {
        float near = PackLane2Windows.minDepth(input);
        return near + (ndc(distance) * 0.5f + 0.5f) * (PackLane2Windows.maxDepth(input) - near);
    }

    @Test
    void theHandStoresTheDepthIrisStores() {
        for (boolean translucent : new boolean[]{false, true}) {
            Lane2CaptureLedger.Input hand = input(Lane2CaptureLedger.InputKind.HAND, translucent);
            for (float distance = 0.06f; distance < 3.0f; distance += 0.07f) {
                float iris = ndc(distance) * FacetPackCompiler.HAND_DEPTH_SCALE * 0.5f + 0.5f;
                assertEquals(iris, stored(hand, distance), 1e-5f, "hand depth at " + distance);
            }
        }
    }

    @Test
    void theArmPassesInFrontOfTheWorldBesideIt() {
        Lane2CaptureLedger.Input hand = input(Lane2CaptureLedger.InputKind.HAND, false);
        Lane2CaptureLedger.Input world = input(Lane2CaptureLedger.InputKind.ENTITY, false);
        assertTrue(stored(hand, 0.9f) < stored(world, 0.2f),
                "an arm 0.9 blocks away is not covered by a blade of grass 0.2 blocks away");
        assertTrue(stored(hand, 0.9f) < 0.56f, "packs recognise the hand by a depth below 0.56");
    }

    @Test
    void everythingElseKeepsTheFullRange() {
        for (Lane2CaptureLedger.InputKind kind : Lane2CaptureLedger.InputKind.values()) {
            if (kind != Lane2CaptureLedger.InputKind.HAND) {
                assertEquals(0.0f, PackLane2Windows.minDepth(input(kind, false)), kind + " near");
                assertEquals(1.0f, PackLane2Windows.maxDepth(input(kind, false)), kind + " far");
            }
        }
    }
}
