package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Leading-zero Custom Sky dimension twins: a lone {@code world01}
 * folder still loads as dimension 1, but when the canonical
 * {@code world1} folder also ships it must win, like the lowercase
 * folder wins over an uppercase twin. Plain dirPath order seated
 * {@code world01} first ({@code '0' < '1'}), so the canonical folder
 * was silently ignored.
 */
class SkyLeadingZeroWorldTwinContractTest {

    private static final String VALID_G5 =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
    private static final byte[] PNG = new byte[] {1, 2, 3};

    private static void putLayer(Map<String, byte[]> files, String dir) {
        files.put(dir + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(dir + "sky1.png", PNG);
    }

    private static String onlyLayerPath(Map<String, byte[]> files, int dimension)
            throws IOException {
        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));
        List<SkyLayer> layers = result.layersFor(dimension);
        assertEquals(1, layers.size());
        assertTrue(result.rejected().isEmpty());
        return layers.get(0).propertiesPath();
    }

    @Test
    void canonicalWorldFolderWinsOverLeadingZeroTwin() throws IOException {
        String canonical = "assets/minecraft/optifine/sky/world1/";
        String twin = "assets/minecraft/optifine/sky/world01/";

        Map<String, byte[]> twinFirst = new LinkedHashMap<>();
        putLayer(twinFirst, twin);
        putLayer(twinFirst, canonical);
        assertEquals(canonical + "sky1.properties", onlyLayerPath(twinFirst, 1));

        Map<String, byte[]> canonicalFirst = new LinkedHashMap<>();
        putLayer(canonicalFirst, canonical);
        putLayer(canonicalFirst, twin);
        assertEquals(canonical + "sky1.properties", onlyLayerPath(canonicalFirst, 1));
    }

    @Test
    void canonicalNegativeAndZeroFoldersWinOverLeadingZeroTwins() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String worldMinus1 = "assets/minecraft/optifine/sky/world-1/";
        putLayer(files, "assets/minecraft/optifine/sky/world-01/");
        putLayer(files, worldMinus1);
        String world0 = "assets/minecraft/optifine/sky/world0/";
        putLayer(files, "assets/minecraft/optifine/sky/world00/");
        putLayer(files, world0);

        assertEquals(worldMinus1 + "sky1.properties", onlyLayerPath(files, -1));
        assertEquals(world0 + "sky1.properties", onlyLayerPath(files, 0));
    }

    @Test
    void loneLeadingZeroFolderStillLoadsAndFewerZerosWin() throws IOException {
        Map<String, byte[]> lone = new LinkedHashMap<>();
        String world01 = "assets/minecraft/optifine/sky/world01/";
        putLayer(lone, world01);
        assertEquals(world01 + "sky1.properties", onlyLayerPath(lone, 1));

        Map<String, byte[]> twins = new LinkedHashMap<>();
        putLayer(twins, "assets/minecraft/optifine/sky/world007/");
        String world07 = "assets/minecraft/optifine/sky/world07/";
        putLayer(twins, world07);
        assertEquals(world07 + "sky1.properties", onlyLayerPath(twins, 7));
    }

    @Test
    void canonicalDimensionSpellingWinsOverUppercaseTwinRanking() throws IOException {
        // Dimension spelling ranks before folder case: WORLD1 names the
        // canonical dimension, world01 does not, so WORLD1 wins; the
        // exact lowercase world1 still beats both.
        Map<String, byte[]> files = new LinkedHashMap<>();
        putLayer(files, "assets/minecraft/optifine/sky/world01/");
        String upper = "assets/minecraft/OPTIFINE/SKY/WORLD1/";
        putLayer(files, upper);
        assertEquals(upper + "sky1.properties", onlyLayerPath(files, 1));

        Map<String, byte[]> exact = new LinkedHashMap<>();
        putLayer(exact, upper);
        String canonical = "assets/minecraft/optifine/sky/world1/";
        putLayer(exact, canonical);
        assertEquals(canonical + "sky1.properties", onlyLayerPath(exact, 1));
    }
}
