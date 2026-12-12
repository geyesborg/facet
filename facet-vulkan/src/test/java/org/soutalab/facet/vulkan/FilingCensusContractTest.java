package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The name-resolution breakdown behind the #1608 filing census ({@code facet.jm.filingCensus}).
 * <p>
 * The census exists to catch an upload filed under a name other than the one its writer bound, so the
 * breakdown it prints must be the resolution {@code uploadTargetName} itself performs - the same three
 * slots, in the same order, with the same fallbacks - rather than a second reading of the bindings that
 * could drift from it. These tests execute the production method against the live binding ledger and
 * judge by its return value, per the contract-test rule.
 */
class FilingCensusContractTest {

    /** Proxy targets bind to nothing: both binding slots read -1 and the resolution is {@code -target}. */
    @Test
    void proxyTargetsResolveToNegativeTargetWithNoBinding() {
        CaptureUploadContext context = CaptureUploadContext.current();
        assertArrayEquals(new int[] { -1, -1, -0x8064 }, context.filingResolution(0x8064));
        assertArrayEquals(new int[] { -1, -1, -0x851B }, context.filingResolution(0x851B));
    }

    /** For a real target the breakdown's resolved slot is exactly what uploadTargetName answers. */
    @Test
    void resolvedSlotMatchesUploadTargetName() {
        CaptureUploadContext context = CaptureUploadContext.current();
        int[] resolution = context.filingResolution(0x0DE1);
        assertEquals(context.uploadTargetName(0x0DE1), resolution[2]);
        // The per-unit slot is the ledger's own answer for the target, not a cached copy.
        assertEquals(NativeTextureBindings.current().boundTexture(0x0DE1), resolution[0]);
        assertEquals(NativeTextureBindings.current().lastBoundTexture(), resolution[1]);
    }

    /**
     * Census v2's fallback predicate: an empty per-unit slot is a fallback whatever name the write
     * landed on - including 0, the complete fall the v1 extent gate could not see - while a proxy
     * target's negative resolution is not a fallback and a bound resolution is not either.
     */
    @Test
    void fallbackPredicateCoversTheCompleteFallButNotProxies() {
        assertTrue(TextureCaptureStore.facet$isFallbackResolution(-1, 338));
        assertTrue(TextureCaptureStore.facet$isFallbackResolution(-1, 0));
        assertFalse(TextureCaptureStore.facet$isFallbackResolution(-1, -0x8064));
        assertFalse(TextureCaptureStore.facet$isFallbackResolution(338, 338));
    }

    /**
     * Census v2's skip gate reads announced identity: a name announced at 512x512 passes, a name
     * announced at any other extent (the 1024x512 atlas whose recorded extent passes through 512x512
     * while being stitched) does not, and neither does a name that was never announced.
     */
    @Test
    void announcedIdentityGateUsesTheAnnouncedExtent() {
        TextureCaptureStore store = VulkanTextureRegistry.captureStore();
        store.facet$noteAnnouncedExtent(910001, 512, 512);
        store.facet$noteAnnouncedExtent(910002, 1024, 512);
        assertTrue(store.facet$announced512(910001));
        assertFalse(store.facet$announced512(910002));
        assertFalse(store.facet$announced512(910003));
    }
}
