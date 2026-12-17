package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for the #1822 copy-into form of {@link FrustumExtractor.View}:
 * {@code copyViewProjInto} delivers exactly the values the cloning accessor
 * returns, writing into a caller-owned scratch never aliases the view (the
 * scratch can be overwritten or reused for the next view without disturbing
 * either view), and the public {@code viewProj()} accessor keeps its
 * defensive-clone semantics for all other callers. Executes the production
 * extraction path; no device is used.
 */
class FrustumViewProjCopyContractTest {

    private static FrustumExtractor.View view(float scale) {
        float[] projection = new float[16];
        float[] modelView = new float[16];
        for (int i = 0; i < 16; i++) {
            projection[i] = (i % 5 == 0) ? scale : 0.0f;
            modelView[i] = (i % 5 == 0) ? 1.0f : 0.0f;
        }
        return FrustumExtractor.extract(new CameraPose(0.0, 0.0, 0.0, 0.0f, 0.0f),
                projection, modelView, FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
    }

    @Test
    void copyIntoDeliversTheSameValuesAsTheCloningAccessor() {
        FrustumExtractor.View view = view(2.0f);
        float[] scratch = new float[16];
        view.copyViewProjInto(scratch);
        assertArrayEquals(view.viewProj(), scratch, 0.0f);
    }

    @Test
    void scratchReuseAcrossViewsDoesNotDisturbEitherView() {
        FrustumExtractor.View first = view(2.0f);
        FrustumExtractor.View second = view(3.0f);
        float[] scratch = new float[16];

        first.copyViewProjInto(scratch);
        float[] firstValues = scratch.clone();
        second.copyViewProjInto(scratch);

        assertArrayEquals(second.viewProj(), scratch, 0.0f);
        assertArrayEquals(firstValues, first.viewProj(), 0.0f);
    }

    @Test
    void mutatingTheScratchDoesNotLeakIntoTheView() {
        FrustumExtractor.View view = view(2.0f);
        float[] scratch = new float[16];
        view.copyViewProjInto(scratch);
        Arrays.fill(scratch, -1.0f);
        float[] again = new float[16];
        view.copyViewProjInto(again);
        assertArrayEquals(view.viewProj(), again, 0.0f);
    }

    @Test
    void copyIntoRejectsAWrongSizedDestination() {
        FrustumExtractor.View view = view(2.0f);
        assertThrows(IllegalArgumentException.class, () -> view.copyViewProjInto(new float[15]));
        assertThrows(NullPointerException.class, () -> view.copyViewProjInto(null));
    }

    @Test
    void cloningAccessorKeepsDefensiveSemantics() {
        FrustumExtractor.View view = view(2.0f);
        float[] snapshot = view.viewProj();
        Arrays.fill(snapshot, 0.0f);
        float[] scratch = new float[16];
        view.copyViewProjInto(scratch);
        assertArrayEquals(scratch, view.viewProj(), 0.0f);
    }
}
