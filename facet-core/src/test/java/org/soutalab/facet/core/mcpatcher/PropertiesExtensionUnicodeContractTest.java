package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code .properties} extension spelling: the extension is recognised
 * ASCII-case-insensitively, like the fixed-name folders, known CTM keys
 * and channel colormap stems. {@code regionMatches(ignoreCase)} also
 * folds Unicode case, so a dotless-i {@code emissive.propert\u0131es} or
 * long-s {@code emissive.propertie\u017f} declared the emissive suffix
 * and stayed silent, a {@code cit.propert\u0131es} installed as the CIT
 * global config, and a CTM rule file with a Unicode-fold extension
 * scanned as a rule, instead of staying dead like any other mistyped
 * extension.
 */
class PropertiesExtensionUnicodeContractTest {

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
    void unicodeEmissiveExtensionsStayDead() throws IOException {
        McPatcherPackScanner.Result dotless = scan(Map.of(
                "assets/minecraft/optifine/emissive.propert\u0131es",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(dotless),
                "a Unicode-fold extension declares nothing, so the default pairing stays");
        assertTrue(dotless.unsupported().isEmpty(),
                () -> "unexpected: " + dotless.unsupported());

        McPatcherPackScanner.Result longS = scan(Map.of(
                "assets/minecraft/optifine/emissive.propertie\u017f",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(longS));
        assertTrue(longS.unsupported().isEmpty(),
                () -> "unexpected: " + longS.unsupported());
    }

    @Test
    void unicodeCitAndCtmExtensionsStayDead() throws IOException {
        McPatcherPackScanner.Result cit = scan(Map.of(
                "assets/minecraft/optifine/cit.propert\u0131es", "method=average\n"));
        assertTrue(cit.unsupported().isEmpty(),
                () -> "a Unicode-fold extension is not the CIT global config: "
                        + cit.unsupported());
        assertTrue(cit.index().scannedProperties().isEmpty(),
                () -> "unexpected: " + cit.index().scannedProperties());

        McPatcherPackScanner.Result ctm = scan(Map.of(
                "assets/minecraft/optifine/ctm/glass.propert\u0131es",
                "method=repeat\ntiles=0\nmatchBlocks=glass\n"));
        assertTrue(ctm.index().ctmRules().isEmpty(),
                "a Unicode-fold extension is not a CTM rule file");
        assertTrue(ctm.index().scannedProperties().isEmpty(),
                () -> "unexpected: " + ctm.index().scannedProperties());
    }

    @Test
    void asciiExtensionsStillInstall() throws IOException {
        McPatcherPackScanner.Result plain = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_glow.png"), pair(plain));
        assertTrue(plain.unsupported().isEmpty(),
                () -> "unexpected: " + plain.unsupported());

        McPatcherPackScanner.Result upper = scan(Map.of(
                "assets/minecraft/optifine/emissive.PROPERTIES",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_glow.png"), pair(upper));
        assertTrue(upper.unsupported().isEmpty(),
                () -> "unexpected: " + upper.unsupported());

        McPatcherPackScanner.Result ctm = scan(Map.of(
                "assets/minecraft/optifine/ctm/glass.PROPERTIES",
                "method=repeat\ntiles=0\nmatchBlocks=glass\n"));
        assertEquals(1, ctm.index().ctmRules().size(),
                "uppercase ASCII extension still scans as a CTM rule");
    }

    @Test
    void typoExtensionAndCanonicalTwinUnchanged() throws IOException {
        McPatcherPackScanner.Result typo = scan(Map.of(
                "assets/minecraft/optifine/emissive.propertiex",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_e.png"), pair(typo));
        assertTrue(typo.unsupported().isEmpty(),
                () -> "unexpected: " + typo.unsupported());

        McPatcherPackScanner.Result twin = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties",
                "suffix.emissive=_plain\n",
                "assets/minecraft/optifine/emissive.propert\u0131es",
                "suffix.emissive=_glow\n"));
        assertEquals(BASE.replace(".png", "_plain.png"), pair(twin),
                "the exact canonical spelling still wins");
        assertTrue(twin.unsupported().isEmpty(),
                () -> "unexpected: " + twin.unsupported());
    }
}
