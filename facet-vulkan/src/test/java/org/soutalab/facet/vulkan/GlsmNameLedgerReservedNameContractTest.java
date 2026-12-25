package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 0 is GL's reserved null name and a negative name is never issued, so no
 * registration seat may enter either in the live-name ledger: the capture
 * entry's isObject consults the ledger with no 0 guard of its own (the
 * GL-less hint guards at its query seats), and a registered 0 would answer
 * glIsTexture/glIsShader true for a name no generation seat handed out -
 * including the 0 a failed creation hands back. The same holds for the
 * null sync. Positive names and syncs register exactly as before.
 * <p>
 * The positive name is drawn from a high range no other test uses: the
 * ledger is the process-wide singleton production uses.
 */
class GlsmNameLedgerReservedNameContractTest {

    private static final int BASE = 930_000;

    @Test
    void reservedAndNegativeNamesNeverEnterTheLedger() {
        GlsmNameLedger ledger = GlsmNameLedger.current();

        ledger.addName(0);
        ledger.addName(-1);
        ledger.addName(0, GlsmNameLedger.NameKind.TEXTURE);
        ledger.addName(-7, GlsmNameLedger.NameKind.SHADER);
        ledger.addNames(0, 1, GlsmNameLedger.NameKind.BUFFER);
        ledger.addNames(-3, 3);

        assertFalse(ledger.isLive(0));
        assertFalse(ledger.isLive(-1));
        assertFalse(ledger.isLive(-7));
        assertFalse(ledger.isLive(-3));
        assertEquals(GlsmNameLedger.NameKind.UNKNOWN, ledger.kindOf(0));
        assertEquals(GlsmNameLedger.NameKind.UNKNOWN, ledger.kindOf(-7));
        assertEquals(0, ledger.leaseGeneration(0));
        assertEquals(0, ledger.leaseGeneration(-1));
    }

    @Test
    void nullAndNegativeSyncsNeverEnterTheLedger() {
        GlsmNameLedger ledger = GlsmNameLedger.current();

        ledger.addSync(0L);
        ledger.addSync(-1L);

        assertFalse(ledger.isLiveSync(0L));
        assertFalse(ledger.isLiveSync(-1L));
    }

    @Test
    void positiveNamesAndSyncsStillRegister() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 1;
        try {
            ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
            assertTrue(ledger.isLive(name));
            assertEquals(GlsmNameLedger.NameKind.TEXTURE, ledger.kindOf(name));
            assertTrue(ledger.leaseGeneration(name) >= 1);
        } finally {
            ledger.removeName(name);
        }
        assertFalse(ledger.isLive(name));

        long sync = ledger.newSync();
        assertTrue(sync > 0L);
        assertTrue(ledger.isLiveSync(sync));
        assertTrue(ledger.removeSync(sync));
        assertFalse(ledger.isLiveSync(sync));
    }
}
