package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.vulkan.GlsmNameLedger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GL-less hint's fence tokens come from the same single window as every other
 * sync issuer (id-collision census 2026-11-30, section B). The hint used to run a
 * private {@code AtomicLong} from 1 while its own {@code glIsSync}/{@code glDeleteSync}
 * consult the name ledger: a hint fence answered {@code glIsSync} false for itself,
 * and its number could collide with - and be retired by - a converter-path sync.
 * The vulkan-side issuers are pinned in SyncNameWindowContractTest.
 */
class CeltiumGllessHintSyncWindowTest {

    private static final int GL_SYNC_GPU_COMMANDS_COMPLETE = 0x9117;

    @Test
    void hintFenceIsItsOwnLiveSync() {
        long fence = CeltiumGllessHint.glFenceSyncId(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        try {
            assertNotEquals(0L, fence, "a fence token is never the null object");
            assertTrue(CeltiumGllessHint.glIsSync(fence),
                    "a fence the hint issued answers glIsSync true for itself");
        } finally {
            CeltiumGllessHint.glDeleteSync(fence);
        }
        assertFalse(CeltiumGllessHint.glIsSync(fence),
                "after glDeleteSync the fence no longer answers as a live sync");
    }

    @Test
    void hintAndLedgerWindowsDoNotCollide() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        long fromLedger = ledger.newSync();
        long fromHint = CeltiumGllessHint.glFenceSyncId(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        try {
            assertNotEquals(fromLedger, fromHint,
                    "the hint and the ledger draw from one window: no number repeats");
            CeltiumGllessHint.glDeleteSync(fromHint);
            assertTrue(ledger.isLiveSync(fromLedger),
                    "deleting a hint fence leaves a ledger sync with a neighbouring number live");
        } finally {
            ledger.removeSync(fromLedger);
            ledger.removeSync(fromHint);
        }
    }
}
