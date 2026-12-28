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
 * The {@code world<dim>} segment is read from its bounds in the path
 * in one digit scan instead of copying the segment and its digits
 * out and rescanning them with {@code Integer.parseInt}. The rulings
 * are unchanged: plain digits only, {@code -} only before a non-zero
 * value, both int bounds land, one past either end (or a long digit
 * run) stays dead, and long leading-zero runs still land.
 */
class SkyPackScannerWorldDimSinglePassContractTest {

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
        return layers.get(0).propertiesPath();
    }

    @Test
    void plainNegativeAndLongLeadingZeroFoldersStillLoad() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String world0 = "assets/minecraft/optifine/sky/world0/";
        putLayer(files, world0);
        String worldMinus1 = "assets/minecraft/optifine/sky/world-1/";
        putLayer(files, worldMinus1);
        String longZeros = "assets/minecraft/optifine/sky/world00000000000000000001/";
        putLayer(files, longZeros);

        assertEquals(world0 + "sky1.properties", onlyLayerPath(files, 0));
        assertEquals(worldMinus1 + "sky1.properties", onlyLayerPath(files, -1));
        assertEquals(longZeros + "sky1.properties", onlyLayerPath(files, 1));
    }

    @Test
    void overflowAndGarbledFoldersStayDead() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String[] dead = {
                "assets/minecraft/optifine/sky/world2147483648/",
                "assets/minecraft/optifine/sky/world-2147483649/",
                "assets/minecraft/optifine/sky/world99999999999999999999999999/",
                "assets/minecraft/optifine/sky/world0002147483648/",
                "assets/minecraft/optifine/sky/world+1/",
                "assets/minecraft/optifine/sky/world-0/",
                "assets/minecraft/optifine/sky/world1x/",
                "assets/minecraft/optifine/sky/world/",
                "assets/minecraft/optifine/sky/world-/",
        };
        for (String dir : dead) {
            putLayer(files, dir);
        }
        String world0 = "assets/minecraft/optifine/sky/world0/";
        putLayer(files, world0);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        assertEquals(1, result.layersFor(0).size());
        assertEquals(world0 + "sky1.properties",
                result.layersFor(0).get(0).propertiesPath());
        assertTrue(result.layersFor(1).isEmpty());
        assertTrue(result.layersFor(-1).isEmpty());
    }

    @Test
    void canonicalAndUppercaseRankingUnchanged() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        putLayer(files, "assets/minecraft/optifine/sky/world01/");
        String upper = "assets/minecraft/OPTIFINE/SKY/WORLD1/";
        putLayer(files, upper);
        assertEquals(upper + "sky1.properties", onlyLayerPath(files, 1));

        String canonical = "assets/minecraft/optifine/sky/world1/";
        putLayer(files, canonical);
        assertEquals(canonical + "sky1.properties", onlyLayerPath(files, 1));
    }
}
