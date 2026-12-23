package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Contract tests for Unicode case-fold CEM folder spellings: the
 * {@code assets/optifine/cem} folder segments and the {@code .jem}
 * extension are fixed ASCII spellings recognised in any ASCII case, but
 * the ignore-case region match also folds Unicode case, so a long-s
 * {@code aſsets/...} or dotless-i {@code optıfine/...} tree loaded its
 * models as the known folders instead of staying dead like other
 * mistyped segments. Matching is ASCII-only; {@code cem}/{@code .jem}
 * have no Unicode fold and move for parity.
 */
class CemPackScannerUnicodeCaseFoldContractTest {

    private static String jem() {
        return "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\", \"model\": \"./hat\" } ] }";
    }

    private static String jpm() {
        return "{ \"translate\": [10, 20, 30],"
                + " \"boxes\": [ { \"coordinates\": [0, 0, 0, 2, 2, 2],"
                + " \"textureOffset\": [0, 0] } ] }";
    }

    private static CemPackScanner.Result scan(String dir) {
        Map<String, byte[]> pack = new TreeMap<>();
        pack.put(dir + "/cow.jem", jem().getBytes(StandardCharsets.UTF_8));
        pack.put(dir + "/hat.jpm", jpm().getBytes(StandardCharsets.UTF_8));
        return CemPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void unicodeFoldFoldersStayDead() {
        CemPackScanner.Result longS = scan("aſsets/minecraft/optifine/cem");
        assertTrue(longS.programs().isEmpty());
        assertTrue(longS.skipped().isEmpty());

        CemPackScanner.Result dotlessI = scan("assets/minecraft/optıfine/cem");
        assertTrue(dotlessI.programs().isEmpty());
        assertTrue(dotlessI.skipped().isEmpty());
    }

    @Test
    void asciiSpellingsInAnyCaseStillLoad() {
        assertEquals(1, scan("assets/minecraft/optifine/cem").programs().size());
        assertEquals(1, scan("ASSETS/minecraft/OPTIFINE/CEM").programs().size());
        assertEquals(1, scan("Assets/minecraft/Optifine/Cem").programs().size());
    }
}
