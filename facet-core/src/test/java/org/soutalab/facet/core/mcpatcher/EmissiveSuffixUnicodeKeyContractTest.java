package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Emissive suffix key spelling: {@code suffix.emissive} is recognised
 * ASCII-case-insensitively, like the fixed-name folders and known CTM
 * keys. {@code equalsIgnoreCase} also folds Unicode case, so a
 * dotless-i {@code suffix.em\u0131ss\u0131ve=} or long-s
 * {@code \u017fuffix.emi\u017f\u017five=} declared the custom suffix
 * and counted as clean keys (honoured, silent), instead of staying
 * unknown config like any other mistyped key.
 */
class EmissiveSuffixUnicodeKeyContractTest {

    private static final String BASE = "assets/minecraft/textures/block/glowstone.png";

    private static McPatcherPackScanner.Result scan(String content) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/emissive.properties",
                content.getBytes(StandardCharsets.UTF_8));
        for (String suffix : new String[] {"", "_e", "_glow", "_plain"}) {
            pack.put("assets/minecraft/textures/block/glowstone" + suffix + ".png",
                    "".getBytes(StandardCharsets.UTF_8));
        }
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static String pair(McPatcherPackScanner.Result r) {
        return r.index().emissiveTextures().get(BASE);
    }

    private static boolean reported(McPatcherPackScanner.Result r) {
        return r.unsupported().stream().anyMatch(u -> u.contains("emissive texture config"));
    }

    @Test
    void unicodeKeysKeepDefaultAndAreReported() throws IOException {
        McPatcherPackScanner.Result dotless = scan("suffix.em\u0131ss\u0131ve=_glow\n");
        assertEquals(BASE.replace(".png", "_e.png"), pair(dotless),
                "a Unicode-fold key declares nothing, so the default pairing stays");
        assertTrue(reported(dotless), () -> "unexpected: " + dotless.unsupported());

        McPatcherPackScanner.Result longS = scan("\u017fuffix.emi\u017f\u017five=_glow\n");
        assertEquals(BASE.replace(".png", "_e.png"), pair(longS));
        assertTrue(reported(longS), () -> "unexpected: " + longS.unsupported());
    }

    @Test
    void asciiKeysStillDeclare() throws IOException {
        McPatcherPackScanner.Result plain = scan("suffix.emissive=_glow\n");
        assertEquals(BASE.replace(".png", "_glow.png"), pair(plain));
        assertTrue(plain.unsupported().isEmpty(), () -> "unexpected: " + plain.unsupported());

        McPatcherPackScanner.Result upper = scan("SUFFIX.EMISSIVE=_glow\n");
        assertEquals(BASE.replace(".png", "_glow.png"), pair(upper));
        assertTrue(upper.unsupported().isEmpty(), () -> "unexpected: " + upper.unsupported());
    }

    @Test
    void typoKeyAndEmptyConfigUnchanged() throws IOException {
        McPatcherPackScanner.Result typo = scan("suffix.emissivx=_glow\n");
        assertEquals(BASE.replace(".png", "_e.png"), pair(typo));
        assertTrue(reported(typo), () -> "unexpected: " + typo.unsupported());

        McPatcherPackScanner.Result empty = scan("");
        assertEquals(BASE.replace(".png", "_e.png"), pair(empty));
        assertTrue(empty.unsupported().isEmpty(), () -> "unexpected: " + empty.unsupported());
    }

    @Test
    void canonicalKeyWinsAndUnicodeTwinIsReported() throws IOException {
        McPatcherPackScanner.Result r =
                scan("suffix.emissive=_plain\nsuffix.em\u0131ss\u0131ve=_glow\n");

        assertEquals(BASE.replace(".png", "_plain.png"), pair(r),
                "the exact canonical spelling still wins");
        assertTrue(reported(r),
                () -> "the Unicode-fold twin is unknown config: " + r.unsupported());
    }
}
