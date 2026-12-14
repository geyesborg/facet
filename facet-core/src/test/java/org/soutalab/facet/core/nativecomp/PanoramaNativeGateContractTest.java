package org.soutalab.facet.core.nativecomp;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.nativecomp.NativePanoramaPlan.Step;
import org.soutalab.facet.core.nativecomp.NativePanoramaPlan.StepKind;
import org.soutalab.facet.core.nativecomp.PanoramaNativeGate.Decision;
import org.soutalab.facet.core.nativecomp.PanoramaNativeGate.DeclineReason;
import org.soutalab.facet.core.nativecomp.PanoramaNativeGate.FrameFacts;
import org.soutalab.facet.core.nativecomp.PanoramaNativeGate.Result;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1609 step-1 panorama guards. These tests execute the production
 * gate and plan (no source grepping): every guard in #1609's non-negotiable list must
 * decline to capture on its own, and the plan must keep its single-submit, ordering
 * invariants. The worst outcome this guards against is a false-positive native
 * engagement on a custom menu (CustomMainMenu / FancyMenu / modpack menus), which
 * must keep today's capture behaviour unchanged.
 */
class PanoramaNativeGateContractTest {

    private static FrameFacts facts(boolean enabled, boolean exact, boolean foreign,
                                    int faces, long generation, boolean reader, int timer) {
        return new FrameFacts(enabled, exact, foreign, faces, generation, reader, timer);
    }

    /** A gate that has drawn a frame at generation 1, so later frames meet it in its usual state. */
    private static PanoramaNativeGate armedGate() {
        PanoramaNativeGate gate = new PanoramaNativeGate();
        Result first = gate.evaluate(facts(true, true, false, 6, 1L, true, 0));
        assertEquals(Decision.RENDER, first.decision(), "the first menu frame is native too");
        return gate;
    }

    @Test
    void allGuardsPassRenders() {
        Result r = armedGate().evaluate(facts(true, true, false, 6, 1L, true, 10));
        assertEquals(Decision.RENDER, r.decision());
        assertEquals(DeclineReason.NONE, r.reason());
        assertFalse(r.declined());
    }

    @Test
    void optOutDeclines() {
        Result r = armedGate().evaluate(facts(false, true, false, 6, 1L, true, 10));
        assertEquals(Decision.DECLINE_CAPTURE, r.decision());
        assertEquals(DeclineReason.OPTED_OUT, r.reason());
    }

    @Test
    void subclassOrReplacementScreenDeclines() {
        // exactVanillaScreen is an identity comparison at the call site; anything that
        // is not the exact GuiMainMenu class (subclass, CustomMainMenu, FancyMenu)
        // arrives here as false and must stay on capture.
        Result r = armedGate().evaluate(facts(true, false, false, 6, 1L, true, 10));
        assertEquals(DeclineReason.NOT_EXACT_VANILLA_SCREEN, r.reason());
    }

    @Test
    void foreignPatchDeclines() {
        Result r = armedGate().evaluate(facts(true, true, true, 6, 1L, true, 10));
        assertEquals(DeclineReason.FOREIGN_PATCH, r.reason());
    }

    @Test
    void missingFaceDeclines() {
        Result r = armedGate().evaluate(facts(true, true, false, 5, 1L, true, 10));
        assertEquals(DeclineReason.FACES_NOT_LOADED, r.reason());
    }

    @Test
    void reloadDrawsTheNewFacesAtOnceEvenUnderAFrozenTimer() {
        PanoramaNativeGate gate = armedGate();
        assertEquals(Decision.RENDER, gate.evaluate(facts(true, true, false, 6, 1L, true, 10)).decision());
        // Not capture, which draws the panorama differently, and not a skip of the old faces.
        assertEquals(Decision.RENDER, gate.evaluate(facts(true, true, false, 6, 2L, true, 10)).decision());
        assertEquals(Decision.SKIP_UNCHANGED, gate.evaluate(facts(true, true, false, 6, 2L, true, 10)).decision());
    }

    @Test
    void frameReaderWithoutHybridGuaranteeDeclines() {
        Result r = armedGate().evaluate(facts(true, true, false, 6, 1L, false, 10));
        assertEquals(DeclineReason.FRAME_READER_UNGUARANTEED, r.reason());
    }

    @Test
    void frozenTimerSkipsAndMovingTimerRenders() {
        PanoramaNativeGate gate = armedGate();
        assertEquals(Decision.RENDER, gate.evaluate(facts(true, true, false, 6, 1L, true, 42)).decision());
        assertEquals(Decision.SKIP_UNCHANGED, gate.evaluate(facts(true, true, false, 6, 1L, true, 42)).decision());
        assertEquals(Decision.RENDER, gate.evaluate(facts(true, true, false, 6, 1L, true, 43)).decision());
    }

    @Test
    void guardOrderIsOptOutFirst() {
        // Even on a foreign-patched custom screen, an opted-out user gets OPTED_OUT:
        // the opt-out is the outermost guard and never depends on other facts.
        Result r = new PanoramaNativeGate().evaluate(facts(false, false, true, 0, 9L, false, 0));
        assertEquals(DeclineReason.OPTED_OUT, r.reason());
    }

    @Test
    void optOutPropertyIsRegistered() {
        assertTrue(FacetDebugFlags.REGISTERED_PROPERTIES.contains("facet.native.panorama"),
                "facet.native.panorama must be registered in FacetDebugFlags");
    }

    @Test
    void planIsSingleSubmitWithOrderedSteps() {
        NativePanoramaPlan plan = NativePanoramaPlan.canonical();
        assertEquals(1, plan.submitsPerFrame());
        List<Step> steps = plan.steps();
        assertEquals(1 + 2 * NativePanoramaPlan.BLUR_ITERATIONS + 1, steps.size());
        assertEquals(StepKind.RENDER_FACES, steps.get(0).kind());
        assertEquals(StepKind.COMPOSITE, steps.get(steps.size() - 1).kind(),
                "composite is last: panorama lands before logo/buttons, as capture does");
        for (int i = 0; i < NativePanoramaPlan.BLUR_ITERATIONS; i++) {
            Step copy = steps.get(1 + 2 * i);
            Step blur = steps.get(2 + 2 * i);
            assertEquals(StepKind.BLUR_COPY, copy.kind());
            assertEquals(i, copy.iteration());
            assertEquals(StepKind.BLUR_DRAW, blur.kind());
            assertEquals(i, blur.iteration());
        }
        assertEquals(6, NativePanoramaPlan.BLUR_ITERATIONS);
        assertEquals(64, NativePanoramaPlan.JITTER_PASSES);
        assertEquals(256, NativePanoramaPlan.FACE_SIZE);
    }

    @Test
    void compositeShowsTheMiddleOfTheBlurredImage() {
        // renderSkybox: 120 / longer side, times the other extent, over 256 texels.
        float[] wide = NativePanoramaPlan.screenCrop(854, 480);
        assertEquals(480 * (120f / 854) / 256, wide[0], 1e-6f);
        assertEquals(120f / 256, wide[1], 1e-6f);
        float[] tall = NativePanoramaPlan.screenCrop(300, 600);
        assertEquals(120f / 256, tall[0], 1e-6f);
        assertEquals(60f / 256, tall[1], 1e-6f);
    }
}
