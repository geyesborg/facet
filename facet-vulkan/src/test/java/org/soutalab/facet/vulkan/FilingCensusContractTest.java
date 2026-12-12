package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
