package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A name range is constructed arithmetically, so the per-name refusal of the
 * reserved/never-issued region is not enough for {@code addNames}: a range
 * starting at or below 0 walks across that region into positive names no
 * generation seat handed out ({@code addNames(-2, 5)} registered 1 and 2),
 * and a range running past {@link Integer#MAX_VALUE} registers its head
 * before wrapping into negative names. Either way the live set, the kind
 * claims and the lease generations move for a call that issued nothing.
 * The whole range is refused before any of it registers; a valid range,
 * including one ending exactly at {@link Integer#MAX_VALUE}, registers
 * exactly as before.
 * <p>
 * The ledger is the process-wide singleton, so each test captures the state
 * it is about to read and asserts the refused range left it unchanged,
 * rather than assuming a name starts untouched. The valid range uses a
 * high base no other test uses.
 */
class GlsmNameLedgerRangeContractTest {

    private static final int BASE = 945_000;

    @Test
    void rangeCrossingTheReservedRegionRegistersNothing() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        boolean live1 = ledger.isLive(1);
        boolean live2 = ledger.isLive(2);
        int lease1 = ledger.leaseGeneration(1);
        int lease2 = ledger.leaseGeneration(2);
        GlsmNameLedger.NameKind kind1 = ledger.kindOf(1);

        ledger.addNames(-2, 5);
        ledger.addNames(0, 3, GlsmNameLedger.NameKind.TEXTURE);

        assertEquals(live1, ledger.isLive(1));
        assertEquals(live2, ledger.isLive(2));
        assertEquals(lease1, ledger.leaseGeneration(1));
        assertEquals(lease2, ledger.leaseGeneration(2));
        assertEquals(kind1, ledger.kindOf(1));
        assertFalse(ledger.isLive(0));
        assertFalse(ledger.isLive(-2));
    }

    @Test
    void rangeWrappingPastMaxValueRegistersNothing() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int head = Integer.MAX_VALUE - 1;
        boolean liveHead = ledger.isLive(head);
        boolean liveMax = ledger.isLive(Integer.MAX_VALUE);
        int leaseHead = ledger.leaseGeneration(head);
        int leaseMax = ledger.leaseGeneration(Integer.MAX_VALUE);

        ledger.addNames(head, 4);
        ledger.addNames(Integer.MAX_VALUE, 2, GlsmNameLedger.NameKind.BUFFER);

        assertEquals(liveHead, ledger.isLive(head));
        assertEquals(liveMax, ledger.isLive(Integer.MAX_VALUE));
        assertEquals(leaseHead, ledger.leaseGeneration(head));
        assertEquals(leaseMax, ledger.leaseGeneration(Integer.MAX_VALUE));
    }

    @Test
    void validRangesStillRegisterWhole() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int first = BASE + 1;
        try {
            ledger.addNames(first, 3, GlsmNameLedger.NameKind.TEXTURE);
            for (int name = first; name < first + 3; name++) {
                assertTrue(ledger.isLive(name));
                assertEquals(GlsmNameLedger.NameKind.TEXTURE, ledger.kindOf(name));
            }
            // A non-positive count stays the no-op it already was.
            ledger.addNames(first + 10, 0);
            ledger.addNames(first + 10, -3);
            assertFalse(ledger.isLive(first + 10));
        } finally {
            for (int name = first; name < first + 3; name++) {
                ledger.removeName(name);
            }
        }

        // Ending exactly at MAX_VALUE is issuable and must not be over-refused.
        int head = Integer.MAX_VALUE - 1;
        boolean liveHead = ledger.isLive(head);
        boolean liveMax = ledger.isLive(Integer.MAX_VALUE);
        try {
            ledger.addNames(head, 2);
            assertTrue(ledger.isLive(head));
            assertTrue(ledger.isLive(Integer.MAX_VALUE));
        } finally {
            if (!liveHead) {
                ledger.removeName(head);
            }
            if (!liveMax) {
                ledger.removeName(Integer.MAX_VALUE);
            }
        }
    }
}
