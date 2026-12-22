package org.soutalab.facet.patch;

import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded switch value ({@code -Dfacet.patch.tweaks=\u001coff},
 * {@code off.tweaks=\u001ctrue}) is not the canonical spelling: switch
 * and file whitespace is ASCII, so it misses like an em-space pad
 * instead of skipping the group through {@code String.trim}.
 */
class PatchLedgerControlPaddedSwitchContractTest {

    private static PatchLedger ledger(String offValue, String switchValue) {
        Properties file = new Properties();
        if (offValue != null) {
            file.setProperty("off.tweaks", offValue);
        }
        Map<String, String> switches = switchValue == null
                ? Map.of() : Map.of("facet.patch.tweaks", switchValue);
        return PatchLedger.of(Paths.get("facet-patches.cfg"), file, switches, false);
    }

    @Test
    void controlPaddedValuesMiss() {
        assertFalse(ledger(null, "\u001coff").isSkipped("tweaks"));
        assertFalse(ledger(null, "off\u001d").isSkipped("tweaks"));
        assertFalse(ledger(null, "\u0001false").isSkipped("tweaks"));
        assertFalse(ledger("\u001ctrue", null).isSkipped("tweaks"));
        assertFalse(ledger("true\u001f", null).isSkipped("tweaks"));
        assertFalse(ledger(null, "\u2003off").isSkipped("tweaks"));
        assertFalse(ledger("\u2003true", null).isSkipped("tweaks"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertTrue(ledger(null, "off").isSkipped("tweaks"));
        assertTrue(ledger(null, " OFF ").isSkipped("tweaks"));
        assertTrue(ledger(null, "\tfalse\r\n").isSkipped("tweaks"));
        assertEquals(PatchLedger.SkipKind.KILL_SWITCH,
                ledger(null, "off").skip("tweaks").kind());
        assertTrue(ledger("true", null).isSkipped("tweaks"));
        assertTrue(ledger(" True ", null).isSkipped("tweaks"));
        assertEquals(PatchLedger.SkipKind.OFF_FILE,
                ledger("true", null).skip("tweaks").kind());
        assertFalse(ledger("yes", null).isSkipped("tweaks"));
        assertFalse(ledger(null, "on").isSkipped("tweaks"));
        assertFalse(ledger(null, null).isSkipped("tweaks"));
    }

    @Test
    void controlPaddedQuarantineReasonKeepsItsPad() {
        Properties file = new Properties();
        file.setProperty("quarantine.tweaks", "\u001capply MixinDirection: gone");
        PatchLedger ledger = PatchLedger.of(
                Paths.get("facet-patches.cfg"), file, Map.of(), false);
        assertTrue(ledger.isSkipped("tweaks"));
        assertEquals("\u001capply MixinDirection: gone",
                ledger.skip("tweaks").reason());
    }
}
