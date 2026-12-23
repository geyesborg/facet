package org.soutalab.facet.patch;

import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code off.<group>} file grammar: {@code true}/{@code 1} skip the group (the sibling boolean
 * grammar), {@code false}/{@code 0} is a deliberate not-off, and any other value keeps the group
 * applied but is reported instead of silently swallowed. Before this, {@code off.tweaks=1} - and
 * {@code =yes}, {@code =off}, any typo - left the group applied with no ignored line, against the
 * ledger's own rule that a misunderstood switch is visible in the log.
 */
class PatchLedgerOffFileValueGrammarContractTest {

    private static PatchLedger ledger(String group, String offValue) {
        Properties file = new Properties();
        if (offValue != null) {
            file.setProperty("off." + group, offValue);
        }
        return PatchLedger.of(Paths.get("facet-patches.cfg"), file, Map.of(), false);
    }

    @Test
    void oneSkipsLikeTrue() {
        for (String value : List.of("1", " 1 ", "\t1\r\n", "true", " True ", "TRUE")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertTrue(ledger.isSkipped("tweaks"), value);
            assertEquals(PatchLedger.SkipKind.OFF_FILE, ledger.skip("tweaks").kind(), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void falseAndZeroStayAppliedAndSilent() {
        for (String value : List.of("false", " False ", "FALSE", "0", " 0 ")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
        assertEquals(List.of(), ledger("tweaks", null).ignoredLines());
    }

    @Test
    void unrecognisedValuesStayAppliedButAreReported() {
        for (String value : List.of("yes", "off", "on", "2", "", "tru", "\u0001true", "\u20031")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(1, ledger.ignoredLines().size(), value + ": " + ledger.ignoredLines());
            String line = ledger.ignoredLines().get(0);
            assertTrue(line.contains("group=tweaks"), line);
            assertTrue(line.contains("why=unrecognised-off-value"), line);
            assertTrue(line.contains("key=off.tweaks"), line);
            assertTrue(line.contains("expected=true/1/false/0"), line);
        }
    }

    @Test
    void essentialGroupReportsOneAsEssentialAndGarbageAsUnrecognised() {
        PatchLedger one = ledger("mechanism", "1");
        assertFalse(one.isSkipped("mechanism"));
        assertEquals(1, one.ignoredLines().size(), one.ignoredLines().toString());
        assertTrue(one.ignoredLines().get(0).contains("why=essential"), one.ignoredLines().toString());

        PatchLedger garbage = ledger("mechanism", "yes");
        assertFalse(garbage.isSkipped("mechanism"));
        assertEquals(1, garbage.ignoredLines().size(), garbage.ignoredLines().toString());
        assertTrue(garbage.ignoredLines().get(0).contains("why=unrecognised-off-value"),
                garbage.ignoredLines().toString());
    }

    @Test
    void quarantineStillSkipsBesideAnUnrecognisedOffValue() {
        Properties file = new Properties();
        file.setProperty("off.tweaks", "yes");
        file.setProperty("quarantine.tweaks", "apply MixinDirection: gone");
        PatchLedger ledger = PatchLedger.of(Paths.get("facet-patches.cfg"), file, Map.of(), false);
        assertTrue(ledger.isSkipped("tweaks"));
        assertEquals(PatchLedger.SkipKind.QUARANTINE, ledger.skip("tweaks").kind());
        assertEquals(1, ledger.ignoredLines().size(), ledger.ignoredLines().toString());
    }
}
