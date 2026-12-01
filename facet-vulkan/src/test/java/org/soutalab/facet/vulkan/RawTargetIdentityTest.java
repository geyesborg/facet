package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The raw-framebuffer and colour-texture identity spaces cannot meet each other or a framebuffer object's own. */
class RawTargetIdentityTest {
    @Test void defaultKeysDepthFreeByTheColourTexture() {
        assertTrue(RenderTargetRegistry.RAW_TEXTURE_IDENTITY,
                "the texture keying is the default since the #440 fix; =false is the opt-out");
        assertEquals(RenderTargetRegistry.rawColorTextureIdentity(42),
                RenderTargetRegistry.rawTargetIdentity(7, 42),
                "a depth-free raw framebuffer is keyed by its colour texture");
        assertEquals(0L, RenderTargetRegistry.rawTargetIdentity(0, 42), "the default framebuffer stays identity 0");
    }

    @Test void depthAttachedKeepsTheCanonicalPairIdentity() {
        long identity = RenderTargetRegistry.rawTargetIdentity(7, 42, 5);
        assertTrue(RenderTargetRegistry.isRawColorDepthIdentity(identity),
                "a depth texture keeps the (colour, depth) canonical identity ahead of the texture keying");
        assertEquals(identity, RenderTargetRegistry.rawTargetIdentity(9, 42, 5),
                "the canonical identity does not depend on the framebuffer name");
    }

    @Test void spacesAreDisjoint() {
        int[] names = { 1, 2, 7, 42, 65535, Integer.MAX_VALUE, -1 };
        for (int a : names) {
            long framebuffer = RenderTargetRegistry.rawFramebufferIdentity(a);
            long texture = RenderTargetRegistry.rawColorTextureIdentity(a);
            assertNotEquals(framebuffer, texture);
            // A framebuffer object's identity is an int identity hash, so both raw spaces sit above 32 bits.
            assertTrue((framebuffer >>> 32) != 0 && (texture >>> 32) != 0);
            for (int b : names) {
                assertNotEquals(RenderTargetRegistry.rawFramebufferIdentity(a), RenderTargetRegistry.rawColorTextureIdentity(b));
            }
        }
    }
}
