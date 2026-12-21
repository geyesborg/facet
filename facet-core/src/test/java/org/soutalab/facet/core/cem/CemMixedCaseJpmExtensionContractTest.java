package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Mixed-case external-model extension: the {@code .jpm} fallback read
 * tried only the resolved spelling and its lower/upper twin
 * ({@code .jpm}/{@code .JPM}), so a pack shipping {@code hat.Jpm}
 * beside a bare {@code "model": "./hat"} reference (or naming
 * {@code ./hat.Jpm} while the file is {@code hat.JPM}) rejected the
 * whole model as a missing external model, even though
 * {@code resolveJpmPath} keeps any-case {@code .jpm} as authored and
 * the scanner accepts any-case {@code .JEM}. Every extension case
 * variant is now tried, resolved spelling first; the stem stays exact
 * and a truly missing file still refuses.
 */
class CemMixedCaseJpmExtensionContractTest {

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
    void bareRefReadsMixedCaseJpmFile() {
        for (String ext : new String[] {".Jpm", ".jPm", ".jpM", ".JPm", ".JpM", ".jPM"}) {
            CemPackScanner.Result result = scan(Map.of(
                    "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                    "assets/minecraft/optifine/cem/hat" + ext, jpm(10)));
            assertEquals(10.0f, translateX(result), 0.001f, ext);
        }
    }

    @Test
    void mixedCaseRefFallsBackToOtherSpellings() {
        CemPackScanner.Result upper = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat.Jpm"),
                "assets/minecraft/optifine/cem/hat.JPM", jpm(10)));
        assertEquals(10.0f, translateX(upper), 0.001f);

        CemPackScanner.Result lower = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat.jPM"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1)));
        assertEquals(1.0f, translateX(lower), 0.001f);
    }

    @Test
    void resolvedSpellingStillWins() {
        // Bare ref: canonical lowercase beats a mixed-case twin.
        CemPackScanner.Result bare = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1),
                "assets/minecraft/optifine/cem/hat.Jpm", jpm(10)));
        assertEquals(1.0f, translateX(bare), 0.001f);

        // Authored mixed spelling beats the lowercase file.
        CemPackScanner.Result authored = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat.Jpm"),
                "assets/minecraft/optifine/cem/hat.jpm", jpm(1),
                "assets/minecraft/optifine/cem/hat.Jpm", jpm(10)));
        assertEquals(10.0f, translateX(authored), 0.001f);
    }

    @Test
    void stemStaysExactAndMissingStillRefuses() {
        CemPackScanner.Result wrongStem = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat"),
                "assets/minecraft/optifine/cem/Hat.Jpm", jpm(10)));
        assertTrue(wrongStem.programs().isEmpty());
        assertEquals(1, wrongStem.skipped().size());

        CemPackScanner.Result missing = scan(Map.of(
                "assets/minecraft/optifine/cem/cow.jem", jem("./hat")));
        assertTrue(missing.programs().isEmpty());
        assertEquals(1, missing.skipped().size());
    }
}
