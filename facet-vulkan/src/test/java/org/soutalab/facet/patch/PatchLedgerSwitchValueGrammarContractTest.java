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
 * The kill-switch value grammar: {@code off}/{@code false} skip the group, {@code on}/{@code true} is a
 * deliberate not-off, and any other value keeps the group applied but is reported instead of silently
 * swallowed. Before this, {@code -Dfacet.patch.tweaks=yes} - and {@code =1}, {@code =of}, any typo - left
 * the group applied with no ignored line, while the sibling {@code off.<group>} file value already
 * reported its unrecognised spellings.
 */
class PatchLedgerSwitchValueGrammarContractTest {

    private static PatchLedger ledger(String group, String switchValue) {
        Map<String, String> switches = switchValue == null
                ? Map.of() : Map.of("facet.patch." + group, switchValue);
        return PatchLedger.of(Paths.get("facet-patches.cfg"), new Properties(), switches, false);
    }

    @Test
    void offAndFalseSkipLikeBefore() {
        for (String value : List.of("off", " OFF ", "\tfalse\r\n", "False")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertTrue(ledger.isSkipped("tweaks"), value);
            assertEquals(PatchLedger.SkipKind.KILL_SWITCH, ledger.skip("tweaks").kind(), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void onAndTrueStayAppliedAndSilent() {
        for (String value : List.of("on", " ON ", "true", "\tTrue\r\n")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
        assertEquals(List.of(), ledger("tweaks", null).ignoredLines());
    }

    @Test
    void unrecognisedValuesStayAppliedButAreReported() {
        for (String value : List.of("yes", "1", "0", "of", "", "\u0001off", "\u2003off")) {
            PatchLedger ledger = ledger("tweaks", value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(1, ledger.ignoredLines().size(), value + ": " + ledger.ignoredLines());
            String line = ledger.ignoredLines().get(0);
            assertTrue(line.contains("group=tweaks"), line);
            assertTrue(line.contains("why=unrecognised-switch-value"), line);
            assertTrue(line.contains("key=facet.patch.tweaks"), line);
            assertTrue(line.contains("expected=off/false/on/true"), line);
        }
    }

    @Test
    void essentialGroupReportsOffAsEssentialAndGarbageAsUnrecognised() {
        PatchLedger off = ledger("mechanism", "off");
        assertFalse(off.isSkipped("mechanism"));
        assertEquals(1, off.ignoredLines().size(), off.ignoredLines().toString());
        assertTrue(off.ignoredLines().get(0).contains("why=essential"), off.ignoredLines().toString());

        PatchLedger garbage = ledger("mechanism", "yes");
        assertFalse(garbage.isSkipped("mechanism"));
        assertEquals(1, garbage.ignoredLines().size(), garbage.ignoredLines().toString());
        assertTrue(garbage.ignoredLines().get(0).contains("why=unrecognised-switch-value"),
                garbage.ignoredLines().toString());

        assertEquals(List.of(), ledger("mechanism", "on").ignoredLines());
    }

    @Test
    void quarantineStillSkipsBesideAnUnrecognisedSwitchValue() {
        Properties file = new Properties();
        file.setProperty("quarantine.tweaks", "apply MixinDirection: gone");
        PatchLedger ledger = PatchLedger.of(Paths.get("facet-patches.cfg"), file,
                Map.of("facet.patch.tweaks", "yes"), false);
        assertTrue(ledger.isSkipped("tweaks"));
        assertEquals(PatchLedger.SkipKind.QUARANTINE, ledger.skip("tweaks").kind());
        assertEquals(1, ledger.ignoredLines().size(), ledger.ignoredLines().toString());
    }
}
