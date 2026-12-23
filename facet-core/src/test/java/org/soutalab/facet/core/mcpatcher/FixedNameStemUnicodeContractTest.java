package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Fixed-name stem spelling: {@code emissive}/{@code cit} (and
 * {@code color}/{@code natural}) stems are recognised
 * ASCII-case-insensitively, like the fixed-name folders and known CTM
 * keys. {@code regionMatches(ignoreCase)} also folds Unicode case, so
 * a dotless-i {@code em\u0131ss\u0131ve.properties} or long-s
 * {@code emi\u017f\u017five.properties} declared the emissive suffix
 * and stayed silent, and a {@code c\u0131t.properties} installed as
 * the CIT global config, instead of staying dead like any other
 * mistyped stem.
 */
class FixedNameStemUnicodeContractTest {

    private static final String BASE = "assets/minecraft/textures/block/glowstone.png";

    private static McPatcherPackScanner.Result scan(Map<String, String> files)
            throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        files.forEach((path, content) ->
                pack.put(path, content.getBytes(StandardCharsets.UTF_8)));
        for (String suffix : new String[] {"", "_e", "_glow", "_plain"}) {
            pack.put("assets/minecraft/textures/block/glowstone" + suffix + ".png",
                    "".getBytes(StandardCharsets.UTF_8));
        }
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static String pair(McPatcherPackScanner.Result r) {
        return r.index().emissiveTextures().get(BASE);
    }

    @Test
    void unicodeEmissiveStemsStayDead() throws IOException {
        McPatcherPackScanner.Result dotless = scan(Map.of(
                "assets/minecraft/optifine/em\u0131ss\u0131ve.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(dotless),
                "a Unicode-fold stem declares nothing, so the default pairing stays");
        assertTrue(dotless.unsupported().isEmpty(),
                () -> "unexpected: " + dotless.unsupported());

        McPatcherPackScanner.Result longS = scan(Map.of(
                "assets/minecraft/optifine/emi\u017f\u017five.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(longS));
        assertTrue(longS.unsupported().isEmpty(),
                () -> "unexpected: " + longS.unsupported());
    }

    @Test
    void unicodeCitStemStaysDead() throws IOException {
        McPatcherPackScanner.Result r = scan(Map.of(
                "assets/minecraft/optifine/c\u0131t.properties", "method=average\n"));

        assertTrue(r.unsupported().isEmpty(),
                () -> "a Unicode-fold stem is not the CIT global config: "
                        + r.unsupported());
    }

    @Test
    void asciiStemsStillInstall() throws IOException {
        McPatcherPackScanner.Result plain = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_glow.png"), pair(plain));
        assertTrue(plain.unsupported().isEmpty(),
                () -> "unexpected: " + plain.unsupported());

        McPatcherPackScanner.Result upper = scan(Map.of(
                "assets/minecraft/optifine/EMISSIVE.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_glow.png"), pair(upper));
        assertTrue(upper.unsupported().isEmpty(),
                () -> "unexpected: " + upper.unsupported());

        McPatcherPackScanner.Result cit = scan(Map.of(
                "assets/minecraft/optifine/CIT.properties", "method=average\n"));
        assertTrue(cit.unsupported().stream()
                        .anyMatch(u -> u.contains("CIT global properties")),
                () -> "uppercase ASCII stem still installs: " + cit.unsupported());
    }

    @Test
    void typoStemAndCanonicalTwinUnchanged() throws IOException {
        McPatcherPackScanner.Result typo = scan(Map.of(
                "assets/minecraft/optifine/emissivx.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(typo));
        assertTrue(typo.unsupported().isEmpty(),
                () -> "unexpected: " + typo.unsupported());

        McPatcherPackScanner.Result twin = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties",
                "suffix.emissive=_plain\n",
                "assets/minecraft/optifine/em\u0131ss\u0131ve.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_plain.png"), pair(twin),
                "the exact canonical spelling still wins");
        assertTrue(twin.unsupported().isEmpty(),
                () -> "unexpected: " + twin.unsupported());
    }
}
