package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The colour/depth pair identity packs each GL name into 20 bits, unlike the
 * framebuffer and colour-texture identities, which keep all 32. Masking a
 * name past those fields aliased distinct pairs onto one chain pair.
 */
class RawColorDepthIdentityRangeContractTest {
    private static final int MAX = 0xFFFFF;

    @Test void inRangePairsKeepTheCanonicalIdentity() {
        long identity = RenderTargetRegistry.rawTargetIdentity(228, 128, 5);
        assertEquals(identity, RenderTargetRegistry.rawTargetIdentity(635, 128, 5));
        assertEquals(identity, RenderTargetRegistry.rawColorDepthIdentity(128, 5));
        assertTrue(RenderTargetRegistry.isRawColorDepthIdentity(identity));
        assertTrue(RenderTargetRegistry.isRawColorDepthIdentity(
                RenderTargetRegistry.rawColorDepthIdentity(MAX, MAX)));
    }

    @Test void pairEncoderRefusesNamesItsFieldsCannotHold() {
        assertThrows(IllegalArgumentException.class,
                () -> RenderTargetRegistry.rawColorDepthIdentity(MAX + 1, 5));
        assertThrows(IllegalArgumentException.class,
                () -> RenderTargetRegistry.rawColorDepthIdentity(128, MAX + 1));
        assertThrows(IllegalArgumentException.class,
                () -> RenderTargetRegistry.rawColorDepthIdentity(-1, 5));
        assertThrows(IllegalArgumentException.class,
                () -> RenderTargetRegistry.rawColorDepthIdentity(128, -1));
    }

    @Test void outOfRangePairFallsBackToTheFramebufferIdentity() {
        // Colour 1 + 2^20 used to alias colour 1's pair identity exactly.
        long aliased = RenderTargetRegistry.rawTargetIdentity(228, 1, 5);
        long large = RenderTargetRegistry.rawTargetIdentity(635, 1 + (1 << 20), 5);
        assertNotEquals(aliased, large);
        assertEquals(RenderTargetRegistry.rawFramebufferIdentity(635), large);
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(large));
        // A negative name takes the same fallback, never a masked pair.
        assertEquals(RenderTargetRegistry.rawFramebufferIdentity(635),
                RenderTargetRegistry.rawTargetIdentity(635, -1, 5));
        assertEquals(RenderTargetRegistry.rawFramebufferIdentity(635),
                RenderTargetRegistry.rawTargetIdentity(635, 128, -1));
    }

    @Test void pairTagIsExact() {
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(
                RenderTargetRegistry.rawFramebufferIdentity(-1)));
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(
                RenderTargetRegistry.rawColorTextureIdentity(-1)));
        // A sign-extended (negative) identity hash has bit 42 set but is
        // not a pair identity.
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(-12345L));
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(0L));
    }
}
