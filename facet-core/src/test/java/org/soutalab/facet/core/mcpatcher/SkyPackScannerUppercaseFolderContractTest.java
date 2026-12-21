package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Uppercase Custom Sky folder segments: a Windows-authored pack shipping
 * {@code OPTIFINE/SKY/WORLD0/} in a zip or on a case-sensitive filesystem
 * must load like the canonical lowercase spelling, and the canonical
 * directory wins when both spellings ship.
 */
class SkyPackScannerUppercaseFolderContractTest {

    private static final String VALID_G5 =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
    private static final byte[] PNG = new byte[] {1, 2, 3};

    @Test
    void uppercaseFoldersLoadLayersAndCelestial() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String optifine = "assets/minecraft/OPTIFINE/SKY/WORLD0/";
        files.put(optifine + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(optifine + "sky1.png", PNG);
        String mcpatcher = "assets/minecraft/MCPATCHER/SKY/WORLD0/";
        files.put(mcpatcher + "sun.properties", "fade=false\n".getBytes(StandardCharsets.UTF_8));
        files.put(mcpatcher + "sun.png", PNG);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals(optifine + "sky1.properties", dim0.get(0).propertiesPath());
        assertEquals(optifine + "sky1.png", dim0.get(0).source());
        assertNotNull(result.sunByDimension().get(0));
        assertEquals(mcpatcher + "sun.properties",
                result.sunByDimension().get(0).propertiesPath());
        assertEquals(mcpatcher + "sun.png", result.sunByDimension().get(0).sourceTexture());
    }

    @Test
    void canonicalLowercaseDirectoryWinsBothShip() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        // Uppercase twin inserted first: enumeration order must not decide.
        String upper = "assets/minecraft/OPTIFINE/SKY/WORLD0/";
        files.put(upper + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(upper + "sky1.png", PNG);
        String lower = "assets/minecraft/optifine/sky/world0/";
        files.put(lower + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(lower + "sky1.png", PNG);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals(lower + "sky1.properties", dim0.get(0).propertiesPath());
        assertEquals(lower + "sky1.png", dim0.get(0).source());
    }

    @Test
    void wrongFoldersStayDeadAndLowercaseControlLoads() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String[] dead = {
                "assets/minecraft/optifine/SKYY/world0/",
                "assets/minecraft/optifinee/sky/world0/",
                "assets/minecraft/optifine/sky/WORLDX/",
                "assets/minecraft/optifine/sky/world/",
        };
        for (String dir : dead) {
            files.put(dir + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
            files.put(dir + "sky1.png", PNG);
        }
        String lower = "assets/minecraft/optifine/sky/world0/";
        files.put(lower + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(lower + "sky1.png", PNG);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals(lower + "sky1.properties", dim0.get(0).propertiesPath());
        assertTrue(result.rejected().isEmpty());
    }
}
