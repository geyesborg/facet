package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Uppercase external-model extension: {@code cow.JEM} loads, but its
 * {@code "model": "./hat"} reference only read {@code hat.jpm} and a
 * {@code "./hat.JPM"} reference got {@code .jpm} appended, so a
 * Windows-authored pack shipping {@code hat.JPM} in a zip or on a
 * case-sensitive file system rejected the whole model as a missing
 * external model. An any-case {@code .jpm} reference is now kept as
 * authored, the resolved spelling is read first (canonical lowercase
 * wins a bare reference), and the other-case extension twin is the
 * fallback read.
 */
class CemUppercaseJpmExtensionContractTest {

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
        Map<String, byte[]> pack = new java.util.TreeMap<>();
        files.forEach((path, text) ->
                pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return CemPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static float translateX(CemPackScanner.Result result) {
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
        return result.programs().get("cow").models().get(0).customPart().translateX();
    }

    @Test
    void bareRefReadsUppercaseJpmFile() {
        CemPackScanner.Result result = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.JPM", jpm(10)));
        assertEquals(10.0f, translateX(result), 0.001f);
    }

    @Test
    void uppercaseRefIsKeptAsAuthored() {
        assertEquals("assets/minecraft/optifine/cem/hat.JPM",
                CemModelParser.resolveJpmPath(
                        "assets/minecraft/optifine/cem/cow.jem", "./hat.JPM"));
        CemPackScanner.Result result = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat.JPM"),
                "assets/minecraft/optifine/cem/hat.JPM", jpm(10)));
        assertEquals(10.0f, translateX(result), 0.001f);
    }

    @Test
    void uppercaseAssetsRootIsPreservedForRootRelativeRefs() {
        // ~/ , / and folder refs resolve against the asset root
        // extracted from the .jem path; an ASSETS/ tree must keep its
        // actual spelling instead of falling back to canonical
        // assets/minecraft/ (which a zip/case-sensitive pack shipping
        // only ASSETS/ does not contain).
        String jem = "ASSETS/minecraft/optifine/cem/cow.jem";
        assertEquals("ASSETS/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "~/shared/hat"));
        assertEquals("ASSETS/minecraft/shared/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "/shared/hat"));
        assertEquals("ASSETS/minecraft/shared/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "shared/hat"));
        // Canonical tree and non-assets fallback are unchanged.
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(
                        "assets/minecraft/optifine/cem/cow.jem", "~/shared/hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath("cow.jem", "~/shared/hat"));
    }

    @Test
    void lowercaseFileWinsBareRefAndUppercaseRefFallsBackToLowercase() {
        CemPackScanner.Result both = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1),
                "assets/minecraft/optifine/cem/hat.JPM", jpm(10)));
        assertEquals(1.0f, translateX(both), 0.001f);

        CemPackScanner.Result fallback = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat.JPM"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1.0f, translateX(fallback), 0.001f);
    }
}
