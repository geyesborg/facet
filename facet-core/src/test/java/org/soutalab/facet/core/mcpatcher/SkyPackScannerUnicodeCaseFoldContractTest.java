package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Custom Sky folder segments and file extensions are fixed ASCII
 * words recognised in any ASCII case. Unicode case folds (long-s,
 * dotless-i) are not those segments: the directory stays dead,
 * like any other mistyped folder, instead of silently naming
 * {@code assets}/{@code optifine}/{@code sky}/{@code .properties}.
 */
class SkyPackScannerUnicodeCaseFoldContractTest {

    private static final String VALID_G5 =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
    private static final byte[] PNG = new byte[] {1, 2, 3};

    private static SkyPackScanner.Result scanDir(String dir, String file)
            throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put(dir + file, VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(dir + "sky1.png", PNG);
        return SkyPackScanner.scan(PackResourceSource.ofMap(files));
    }

    @Test
    void unicodeFoldFoldersAndExtensionStayDead() throws IOException {
        String[] deadDirs = {
                "a\u017fsets/minecraft/optifine/sky/world0/",
                "assets/minecraft/opt\u0131fine/sky/world0/",
                "assets/minecraft/optifine/\u017fky/world0/",
        };
        for (String dir : deadDirs) {
            SkyPackScanner.Result result = scanDir(dir, "sky1.properties");
            assertTrue(result.layersFor(0).isEmpty(), dir);
            assertTrue(result.isEmpty(), dir);
        }

        SkyPackScanner.Result extension = scanDir(
                "assets/minecraft/optifine/sky/world0/", "sky1.propert\u0131es");
        assertTrue(extension.layersFor(0).isEmpty());
        assertTrue(extension.isEmpty());
    }

    @Test
    void asciiFoldersAndExtensionsInAnyCaseStillLoad() throws IOException {
        SkyPackScanner.Result upper = scanDir(
                "ASSETS/minecraft/OPTIFINE/SKY/WORLD0/", "sky1.PROPERTIES");
        assertEquals(1, upper.layersFor(0).size());
        assertEquals("ASSETS/minecraft/OPTIFINE/SKY/WORLD0/sky1.PROPERTIES",
                upper.layersFor(0).get(0).propertiesPath());

        SkyPackScanner.Result lower = scanDir(
                "assets/minecraft/optifine/sky/world0/", "sky1.properties");
        assertEquals(1, lower.layersFor(0).size());
        assertEquals("assets/minecraft/optifine/sky/world0/sky1.png",
                lower.layersFor(0).get(0).source());
    }
}
