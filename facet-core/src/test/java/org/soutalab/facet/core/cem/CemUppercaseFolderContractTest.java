package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Uppercase CEM folder segments: a Windows-authored pack shipping
 * {@code OPTIFINE/CEM/cow.jem} in a zip or on a case-sensitive filesystem
 * must load like the canonical lowercase spelling (external {@code .jpm}
 * references resolve inside the actual folder), the canonical directory
 * wins when both spellings ship, and {@code mcpatcher/cem} stays ignored.
 */
class CemUppercaseFolderContractTest {

    private static String jem(String modelRef) {
        return "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\", \"model\": \""
                + modelRef + "\" } ] }";
    }

    private static String jpm(int translateX) {
        return "{ \"translate\": [" + translateX + ", 20, 30],"
                + " \"boxes\": [ { \"coordinates\": [0, 0, 0, 2, 2, 2],"
                + " \"textureOffset\": [0, 0] } ] }";
    }

    private static CemPackScanner.Result scan(Map<String, String> files) {
        Map<String, byte[]> pack = new TreeMap<>();
        files.forEach((path, text) ->
                pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return CemPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static float translateX(CemPackScanner.Result result) {
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
        return result.programs().get("cow").models().get(0).customPart().translateX();
    }

    @Test
    void uppercaseFoldersLoadAndResolveExternalModel() {
        CemPackScanner.Result result = scan(Map.of(
                "assets/minecraft/OPTIFINE/CEM/cow.jem", jem("./hat"),
                "assets/minecraft/OPTIFINE/CEM/hat.jpm", jpm(10)));
        assertEquals(10.0f, translateX(result), 0.001f);
    }

    @Test
    void canonicalLowercaseDirectoryWinsBothShip() {
        CemPackScanner.Result both = scan(Map.of(
                "assets/minecraft/OPTIFINE/CEM/cow.jem", jem("./hat"),
                "assets/minecraft/OPTIFINE/CEM/hat.jpm", jpm(10),
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1.0f, translateX(both), 0.001f);

        // Folder rank outranks extension: lowercase folder with an
        // uppercase extension still beats the uppercase folder.
        CemPackScanner.Result folderFirst = scan(Map.of(
                "assets/minecraft/OPTIFINE/CEM/cow.jem", jem("./hat"),
                "assets/minecraft/OPTIFINE/CEM/hat.jpm", jpm(10),
                "assets/minecraft/optifine/cem/cow.JEM", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1.0f, translateX(folderFirst), 0.001f);
    }

    @Test
    void uppercaseAssetsFolderLoadsAndCanonicalSpellingWinsBothShip() {
        CemPackScanner.Result result = scan(Map.of(
                "ASSETS/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "ASSETS/minecraft/optifine/cem/hat.jpm", jpm(10)));
        assertEquals(10.0f, translateX(result), 0.001f,
                "uppercase ASSETS loads, .jpm resolves in the actual folder");

        CemPackScanner.Result both = scan(Map.of(
                "ASSETS/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "ASSETS/minecraft/optifine/cem/hat.jpm", jpm(10),
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1.0f, translateX(both), 0.001f,
                "canonical lowercase assets wins when both spellings ship");

        // Namespace stays exact: ASSETS/MINECRAFT/... is not a CEM path.
        CemPackScanner.Result wrongNamespace = scan(Map.of(
                "ASSETS/MINECRAFT/optifine/cem/cow.jem", jem("./hat"),
                "ASSETS/MINECRAFT/optifine/cem/hat.jpm", jpm(10)));
        assertTrue(wrongNamespace.programs().isEmpty());
        assertTrue(wrongNamespace.skipped().isEmpty());
    }

    @Test
    void mcpatcherAndWrongFoldersStayDeadAndSubfolderIsRecorded() {
        CemPackScanner.Result result = scan(Map.of(
                "assets/minecraft/MCPATCHER/CEM/cow.jem", jem("./hat"),
                "assets/minecraft/mcpatcher/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifinee/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cemm/cow.jem", jem("./hat"),
                "assets/minecraft/OPTIFINE/CEM/sub/nested.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1, result.programs().size());
        assertEquals(1.0f,
                result.programs().get("cow").models().get(0).customPart().translateX(),
                0.001f);
        assertEquals(1, result.skipped().size(), result.skipped().toString());
        assertTrue(result.skipped().get(0).path().endsWith("CEM/sub/nested.jem"));
    }
}
