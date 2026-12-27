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
 * The four switch/file value readers ({@code off}/{@code false} and {@code on}/{@code true} on the
 * kill switch, {@code true}/{@code 1} and {@code false}/{@code 0} in the file) compare the trimmed
 * bounds in place instead of materialising the trim substring and then a lower-cased copy of it for
 * every group. These assertions describe the pre-change ruling: ASCII case and surrounding ASCII
 * whitespace are ignored, a control or Unicode pad is not switch whitespace, and a non-ASCII
 * spelling keeps the original {@code toLowerCase(Locale.ROOT)} ruling (a long-s or fullwidth
 * spelling never folded onto the ASCII one).
 */
class PatchLedgerSwitchValueInPlaceContractTest {

    private static PatchLedger switchLedger(String switchValue) {
        return PatchLedger.of(Paths.get("facet-patches.cfg"), new Properties(),
                Map.of("facet.patch.tweaks", switchValue), false);
    }

    private static PatchLedger fileLedger(String offValue) {
        Properties file = new Properties();
        file.setProperty("off.tweaks", offValue);
        return PatchLedger.of(Paths.get("facet-patches.cfg"), file, Map.of(), false);
    }

    @Test
    void killSwitchOffSpellingsStillSkip() {
        for (String value : List.of("off", "OFF", " Off ", "\u000bOfF\f", "false", "FALSE",
                "\tFaLsE\r\n")) {
            PatchLedger ledger = switchLedger(value);
            assertTrue(ledger.isSkipped("tweaks"), value);
            assertEquals(PatchLedger.SkipKind.KILL_SWITCH, ledger.skip("tweaks").kind(), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void killSwitchOnSpellingsStayAppliedAndSilent() {
        for (String value : List.of("on", "ON", " On ", "true", "TRUE", "\u000bTrUe\f")) {
            PatchLedger ledger = switchLedger(value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void fileOffSpellingsStillSkip() {
        for (String value : List.of("true", "TRUE", " True ", "1", " 1 ", "\t1\r\n")) {
            PatchLedger ledger = fileLedger(value);
            assertTrue(ledger.isSkipped("tweaks"), value);
            assertEquals(PatchLedger.SkipKind.OFF_FILE, ledger.skip("tweaks").kind(), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void fileNotOffSpellingsStayAppliedAndSilent() {
        for (String value : List.of("false", "FALSE", " False ", "0", " 0 ", "\u000b0\f")) {
            PatchLedger ledger = fileLedger(value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(List.of(), ledger.ignoredLines(), value);
        }
    }

    @Test
    void paddedOrNonAsciiSpellingsStayUnrecognised() {
        for (String value : List.of("\u001coff", "off\u001c", "\u2003off", "off\u00a0",
                "fal\u017fe", "\uff4f\uff46\uff46", "o\u212aff", "of", "offf", "onn", "")) {
            PatchLedger ledger = switchLedger(value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(1, ledger.ignoredLines().size(), value + ": " + ledger.ignoredLines());
        }
        for (String value : List.of("\u001ctrue", "\u20031", "tru\u00e9", "\uff11", "2", "yes")) {
            PatchLedger ledger = fileLedger(value);
            assertFalse(ledger.isSkipped("tweaks"), value);
            assertEquals(1, ledger.ignoredLines().size(), value + ": " + ledger.ignoredLines());
        }
    }
}
