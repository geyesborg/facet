package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * perfnext9: the name ledger's five collections were boxed
 * ({@code HashSet<Integer>}, {@code HashMap<Integer, NameKind>},
 * {@code HashSet<Long>}, {@code HashMap<Integer, Integer>},
 * {@code HashSet<Integer>}) even though every key is a GL name minted past
 * the Integer cache or a 64-bit sync id, so each gen/delete/glIs* dispatch
 * paid boxings. They are now fastutil primitive collections. The semantics
 * that must not move: an absent overflow name reads lease generation 0 (the
 * primitive map's default), an untagged name reads {@code UNKNOWN} from
 * {@code kindOf}, and the sync ledger keeps its synchronized shape.
 * <p>
 * Names are drawn from a high range no other test uses: the ledger is the
 * process-wide singleton production uses.
 */
class GlsmNameLedgerPrimitiveContractTest {

    private static final int BASE = 920_000;

    private static Object fieldOf(String name) throws Exception {
        Field field = GlsmNameLedger.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(GlsmNameLedger.current());
    }

    @Test
    void ledgersArePrimitiveCollections() throws Exception {
        assertTrue(fieldOf("liveNames") instanceof IntOpenHashSet);
        assertTrue(fieldOf("nameKinds") instanceof Int2ObjectOpenHashMap);
        assertTrue(fieldOf("liveSync") instanceof LongOpenHashSet);
        assertTrue(fieldOf("leaseGenerationsOverflow") instanceof Int2IntOpenHashMap);
        assertTrue(fieldOf("nullAllocatedNames") instanceof IntOpenHashSet);
    }

    @Test
    void lifecyclePreservesKindNullAllocatedAndSyncAnswers() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 1;

        assertFalse(ledger.isLive(name));
        assertEquals(GlsmNameLedger.NameKind.UNKNOWN, ledger.kindOf(name));

        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        assertTrue(ledger.isLive(name));
        assertEquals(GlsmNameLedger.NameKind.TEXTURE, ledger.kindOf(name));

        ledger.markNullAllocated(name);
        assertTrue(ledger.isNullAllocated(name));

        assertTrue(ledger.removeName(name));
        assertFalse(ledger.isLive(name));
        assertFalse(ledger.isNullAllocated(name));
        assertEquals(GlsmNameLedger.NameKind.UNKNOWN, ledger.kindOf(name));
        assertFalse(ledger.removeName(name));

        long sync = ledger.newSync();
        assertTrue(ledger.isLiveSync(sync));
        assertTrue(ledger.removeSync(sync));
        assertFalse(ledger.isLiveSync(sync));
    }

    @Test
    void overflowLeaseGenerationReadsAbsentAsZeroAndCounts() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int huge = Integer.MAX_VALUE - 7;

        assertEquals(0, ledger.leaseGeneration(huge));
        ledger.addName(huge);
        assertEquals(1, ledger.leaseGeneration(huge));
        ledger.removeName(huge);
        ledger.addName(huge);
        assertEquals(2, ledger.leaseGeneration(huge));
        ledger.removeName(huge);
    }
}
