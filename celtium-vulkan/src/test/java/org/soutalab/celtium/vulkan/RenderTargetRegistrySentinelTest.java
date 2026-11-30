package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.vulkan.RenderTargetRegistry.ImageSlot;

/**
 * The frame-identity 0 sentinel, pinned: identity 0 routes to the default pair and is never
 * recorded as a name's identity, while "no identity recorded" answers {@code Long.MIN_VALUE}.
 * The reservation is safe only because real framebuffer identities are
 * {@code System.identityHashCode} values, which are never 0 on HotSpot-family JVMs (0 in the
 * mark word encodes "hash not yet computed"). The last test states that premise in executable
 * form: on a JVM where it stopped holding, this fails loudly instead of a live framebuffer
 * silently aliasing the window.
 */
class RenderTargetRegistrySentinelTest {

    @Test
    void identityZeroIsTheDefaultPairAndEverythingElseTheChainPair() {
        assertEquals(ImageSlot.DEFAULT_PAIR, ImageSlot.forNonMainIdentity(0L));
        assertEquals(ImageSlot.CHAIN_PAIR, ImageSlot.forNonMainIdentity(1L));
        assertEquals(ImageSlot.CHAIN_PAIR, ImageSlot.forNonMainIdentity(0x512b5e2L));
        assertEquals(ImageSlot.CHAIN_PAIR, ImageSlot.forNonMainIdentity(Long.MAX_VALUE));
    }

    @Test
    void identityZeroIsNeverRecordedForAName() {
        RenderTargetRegistry registry = new RenderTargetRegistry();
        registry.noteFramebufferName(0L, 77);
        assertEquals(Long.MIN_VALUE, registry.identityForFramebufferName(77),
                "identity 0 (the unbind) must not be recorded");
        registry.noteFramebufferName(123456L, 77);
        assertEquals(123456L, registry.identityForFramebufferName(77));
        assertEquals(Long.MIN_VALUE, registry.identityForFramebufferName(78),
                "an unrecorded name answers MIN_VALUE, never the map's 0");
    }

    @Test
    void identityHashCodeIsNeverZeroOnThisJvm() {
        for (int i = 0; i < 4096; i++) {
            assertNotEquals(0, System.identityHashCode(new Object()),
                    "the 0 sentinel's safety rests on this JVM premise");
        }
    }
}
