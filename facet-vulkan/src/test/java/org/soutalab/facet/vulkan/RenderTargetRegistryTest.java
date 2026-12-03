package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.ImageSlot;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderTargetRegistryTest {

    @Test
    void repeatBindClearAndLayoutQueriesPreserveBookkeeping() {
        RenderTargetRegistry registry = new RenderTargetRegistry();
        long mainId = RenderTargetRegistry.rawFramebufferIdentity(1);
        long chainId = RenderTargetRegistry.rawFramebufferIdentity(2);

        assertEquals(ImageSlot.MAIN, registry.noteBind(mainId, true, "main"));
        assertEquals(ImageSlot.CHAIN_PAIR, registry.noteBind(chainId, false, "chain"));
        // Repeat binds overwrite slot/main/generation cleanly in place.
        assertEquals(ImageSlot.CHAIN_PAIR, registry.noteBind(chainId, false, "chain"));
        assertEquals(ImageSlot.MAIN, registry.slotFor(mainId));
        assertEquals(ImageSlot.CHAIN_PAIR, registry.slotFor(chainId));

        registry.noteLayout(ImageSlot.MAIN, 2);
        registry.noteLayout(ImageSlot.MAIN, 5);
        assertEquals(5, registry.layoutOf(ImageSlot.MAIN));

        registry.noteChainPairCleared(chainId, 41L, mainId);
        registry.noteChainPairCleared(chainId, 42L, chainId);
        assertEquals(42L, registry.chainPairClearedFrame(chainId));
        assertEquals(chainId, registry.chainPairClearContentIdentity(chainId));

        registry.noteChainPairLayout(chainId, 3);
        registry.noteChainPairLayout(chainId, 7);
        assertEquals(7, registry.chainPairLayoutOf(chainId));

        registry.noteFrameTargetReplaced();
        assertEquals(-1, registry.layoutOf(ImageSlot.MAIN));
        assertEquals(-1, registry.chainPairLayoutOf(chainId));

        registry.forgetChainPair(chainId);
        assertEquals(-1L, registry.chainPairClearedFrame(chainId));
    }
}
