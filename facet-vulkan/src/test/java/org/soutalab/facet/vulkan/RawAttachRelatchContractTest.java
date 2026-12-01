package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #440: the re-latch decision of
 * {@code Lane2ImmediateRecorder.facet$attachRelatchApplies} - the half of the radar-icon fix the
 * census contract ({@link RawTextureIdentityContractTest}) cannot pin, because it is about where
 * draws are recorded, not about which identity a name resolves to.
 * <p>
 * The scenario is Xaero's {@code RadarIconCreator.getFinalIcon} as the M-A static recheck read it
 * from the jar: bind the atlas framebuffer (its colour attachment is still the previous atlas
 * texture), call {@code setFramebufferTexture} with the new atlas texture - the stub files the
 * attach and the recorder is notified with {@code selectTarget = false} - then draw the icon quad.
 * GL sends that draw to the new attachment; before the fix the recorder's current target stayed
 * latched to the identity the bind had computed from the previous attachment, so the draw landed
 * in the previous texture's pair while the new texture's samples resolve to its own pair.
 */
class RawAttachRelatchContractTest {

    private static final long PREVIOUS =
            RenderTargetRegistry.rawColorTextureIdentity(RawTextureIdentityForkMain.ATLAS_A);
    private static final long NEXT =
            RenderTargetRegistry.rawColorTextureIdentity(RawTextureIdentityForkMain.ATLAS_B);
    private static final long OTHER = RenderTargetRegistry.rawFramebufferIdentity(99);

    @Test
    void attachOnTheBoundFramebufferWithAChangedIdentityRelatches() {
        assertTrue(Lane2ImmediateRecorder.facet$attachRelatchApplies(false, PREVIOUS, NEXT, PREVIOUS),
                "bind, swap attachment, draw: the draw must follow the new attachment");
    }

    @Test
    void attachOnAnUnboundFramebufferNeverMovesTheCurrentTarget() {
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(false, PREVIOUS, NEXT, OTHER),
                "a DSA attach on a framebuffer that is not bound is not a bind");
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(false, PREVIOUS, NEXT, NEXT),
                "the current target already naming the new identity is not this framebuffer's latch");
    }

    @Test
    void bindSideRegistrationLatchesByItself() {
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(true, PREVIOUS, NEXT, PREVIOUS),
                "selectTarget registrations latch through the bind path, never through the re-latch");
    }

    @Test
    void unchangedIdentityDoesNotRelatch() {
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(false, PREVIOUS, PREVIOUS, PREVIOUS),
                "an attach that changes nothing (same texture re-attached) must not churn the target");
    }

    @Test
    void firstRegistrationHasNothingToRelatchFrom() {
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(
                false, Long.MIN_VALUE, NEXT, Long.MIN_VALUE),
                "a construction-time attach has no previous identity to compare against");
        assertFalse(Lane2ImmediateRecorder.facet$attachRelatchApplies(
                false, Long.MIN_VALUE, NEXT, PREVIOUS),
                "and it must not move a target some other framebuffer owns");
    }
}
