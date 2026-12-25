package org.soutalab.facet.patch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code recordQuarantine} writes through a sibling {@code .tmp} and moves it into place; the
 * success path already pins that the temporary is not left behind. A failed store or move left
 * it there instead - a file carrying a quarantine line that was never recorded, sitting in the
 * config directory the user is told to repair by hand. A failed record now removes its own
 * temporary and leaves whatever was at the ledger path untouched.
 */
class PatchLedgerFailedRecordTemporaryContractTest {

    @TempDir
    Path temp;

    private Path ledgerFile() {
        return this.temp.resolve("facet-patches.cfg");
    }

    private Path temporary() {
        return this.temp.resolve("facet-patches.cfg.tmp");
    }

    @Test
    void aFailedMoveLeavesNoTemporaryAndKeepsTheLedgerPathUntouched() throws IOException {
        // The ledger path is a non-empty directory: the temporary is stored fine, then the
        // atomic move over it fails and the record reports false.
        Path directory = Files.createDirectory(ledgerFile());
        Path child = Files.writeString(directory.resolve("keep.txt"), "keep", StandardCharsets.UTF_8);
        PatchLedger ledger = PatchLedger.load(ledgerFile(), Map.of(), false);

        assertFalse(ledger.recordQuarantine("tweaks", "apply MixinDirection: gone"),
                "the move over a non-empty directory cannot succeed");
        assertFalse(Files.exists(temporary()),
                "a failed record must not leave its temporary, with its unrecorded quarantine line, behind");
        assertEquals("keep", Files.readString(child, StandardCharsets.UTF_8),
                "the failed record leaves the ledger path exactly as it found it");
    }

    @Test
    void aSuccessfulRecordStillMovesTheTemporaryIntoPlace() throws IOException {
        PatchLedger ledger = PatchLedger.load(ledgerFile(), Map.of(), false);

        assertTrue(ledger.recordQuarantine("tweaks", "apply MixinDirection: gone"));
        assertFalse(Files.exists(temporary()), "the temporary is moved into place, not left behind");
        assertTrue(PatchLedger.load(ledgerFile(), Map.of(), false).isSkipped("tweaks"),
                "the recorded quarantine is read back on the next launch");
    }

    @Test
    void anUnreadableExistingLedgerIsNotClobberedAndLeavesNoTemporary() throws IOException {
        // A malformed unicode escape makes Properties.load refuse the existing file before any
        // temporary is opened; the record fails and the user's file stays byte-identical.
        String corrupt = "quarantine.tweaks=\\u12\n";
        Files.writeString(ledgerFile(), corrupt, StandardCharsets.UTF_8);
        PatchLedger ledger = PatchLedger.load(ledgerFile(), Map.of(), false);

        assertFalse(ledger.recordQuarantine("sky", "apply ForgeCloudCellsMixin: gone"));
        assertEquals(corrupt, Files.readString(ledgerFile(), StandardCharsets.UTF_8),
                "a record that could not read the existing ledger must not replace it");
        assertFalse(Files.exists(temporary()), "no temporary is left behind");
    }
}
