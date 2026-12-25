package org.soutalab.facet.patch;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The skip remedy must name the ledger file this launch actually read. {@code -Dfacet.patch.file}
 * relocates that file, but {@code skippedLine} hardcoded {@code config/facet-patches.cfg}, so a
 * relocated launch told the user to delete the line from a file it never read - the delete changed
 * nothing and the group stayed skipped. The default path keeps its established spelling.
 */
class PatchLedgerRelocatedRemedyContractTest {

    private static Properties fileProps(String... keyValues) {
        Properties properties = new Properties();
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.setProperty(keyValues[i], keyValues[i + 1]);
        }
        return properties;
    }

    @Test
    void aRelocatedOffFileRemedyNamesTheRelocatedFile() {
        Path relocated = Paths.get("elsewhere", "my-ledger.cfg");
        PatchLedger ledger = PatchLedger.of(relocated, fileProps("off.tweaks", "true"), Map.of(), false);

        String line = ledger.skippedLine("tweaks");
        assertTrue(line.contains("remedy=delete off.tweaks from " + relocated + " to retry"), line);
        assertFalse(line.contains("config/" + PatchLedger.FILE_NAME), line);
    }

    @Test
    void aRelocatedQuarantineRemedyNamesTheRelocatedFile() {
        Path relocated = Paths.get("elsewhere", "my-ledger.cfg");
        PatchLedger ledger = PatchLedger.of(relocated,
                fileProps("quarantine.sky", "apply ForgeCloudCellsMixin: anchor missing"), Map.of(), false);

        String line = ledger.skippedLine("sky");
        assertTrue(line.contains("remedy=delete quarantine.sky from " + relocated + " to retry"), line);
        assertFalse(line.contains("config/" + PatchLedger.FILE_NAME), line);
    }

    @Test
    void theDefaultLedgerRemedyKeepsItsEstablishedSpelling() {
        Path standard = Paths.get("config", PatchLedger.FILE_NAME);
        PatchLedger ledger = PatchLedger.of(standard, fileProps("off.tweaks", "true"), Map.of(), false);

        String line = ledger.skippedLine("tweaks");
        assertTrue(line.contains("remedy=delete off.tweaks from config/" + PatchLedger.FILE_NAME + " to retry"),
                line);
    }
}
