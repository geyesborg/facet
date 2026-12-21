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
 * Plus-signed and signed-zero Custom Sky dimension folders: the
 * {@code world<dim>} grammar writes plain digits, with {@code -} only
 * for a non-zero negative dimension, so {@code world+1} and
 * {@code world-0} stay dead like {@code worldX} instead of landing as
 * the plain dimension folder.
 */
class SkyPlusSignedWorldDimensionContractTest {

    private static final String VALID_G5 =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
    private static final byte[] PNG = new byte[] {1, 2, 3};

    private static void putLayer(Map<String, byte[]> files, String dir) {
        files.put(dir + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
        files.put(dir + "sky1.png", PNG);
    }

    @Test
    void plusSignedAndSignedZeroWorldFoldersStayDead() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String[] dead = {
                "assets/minecraft/optifine/sky/world+1/",
                "assets/minecraft/optifine/sky/world-0/",
                "assets/minecraft/optifine/sky/world-00/",
                "assets/minecraft/optifine/sky/WORLD+2/",
        };
        for (String dir : dead) {
            putLayer(files, dir);
        }
        String world0 = "assets/minecraft/optifine/sky/world0/";
        putLayer(files, world0);
        String world01 = "assets/minecraft/optifine/sky/world01/";
        putLayer(files, world01);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals(world0 + "sky1.properties", dim0.get(0).propertiesPath());
        List<SkyLayer> dim1 = result.layersFor(1);
        assertEquals(1, dim1.size());
        assertEquals(world01 + "sky1.properties", dim1.get(0).propertiesPath());
        assertTrue(result.layersFor(2).isEmpty());
        assertTrue(result.rejected().isEmpty());
    }

    @Test
    void negativeAndUppercaseWorldFoldersStillLoad() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String worldMinus1 = "assets/minecraft/optifine/sky/world-1/";
        putLayer(files, worldMinus1);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dimMinus1 = result.layersFor(-1);
        assertEquals(1, dimMinus1.size());
        assertEquals(worldMinus1 + "sky1.properties", dimMinus1.get(0).propertiesPath());

        Map<String, byte[]> upperFiles = new LinkedHashMap<>();
        String upper = "assets/minecraft/OPTIFINE/SKY/WORLD-1/";
        putLayer(upperFiles, upper);

        SkyPackScanner.Result upperResult =
                SkyPackScanner.scan(PackResourceSource.ofMap(upperFiles));

        List<SkyLayer> upperDim = upperResult.layersFor(-1);
        assertEquals(1, upperDim.size());
        assertEquals(upper + "sky1.properties", upperDim.get(0).propertiesPath());
    }

    @Test
    void garbledWorldFoldersStayDeadAndControlLoads() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String[] dead = {
                "assets/minecraft/optifine/sky/worldX/",
                "assets/minecraft/optifine/sky/world/",
                "assets/minecraft/optifine/sky/world-/",
                "assets/minecraft/optifine/sky/world--1/",
        };
        for (String dir : dead) {
            putLayer(files, dir);
        }
        String world0 = "assets/minecraft/optifine/sky/world0/";
        putLayer(files, world0);

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals(world0 + "sky1.properties", dim0.get(0).propertiesPath());
        assertTrue(result.rejected().isEmpty());
    }
}
