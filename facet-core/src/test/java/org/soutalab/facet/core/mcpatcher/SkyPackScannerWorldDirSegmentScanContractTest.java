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
 * {@code SkyPackScanner.parseWorldDir} segment ruling, pinned for the
 * in-place slash scan that replaced {@code path.split("/")}: exactly
 * six segments (empty interior segments count, they are not dropped),
 * assets/root/sky recognised ASCII case-insensitively, the namespace
 * and directory spelling kept exact, and the canonical lowercase
 * directory still winning a both-ship twin by spelling rank.
 */
class SkyPackScannerWorldDirSegmentScanContractTest {

    private static final String VALID_G5 =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
    private static final byte[] PNG = new byte[] {1, 2, 3};

    private static Map<String, byte[]> pack(String... dirs) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String dir : dirs) {
            files.put(dir + "sky1.properties", VALID_G5.getBytes(StandardCharsets.UTF_8));
            files.put(dir + "sky1.png", PNG);
        }
        return files;
    }

    @Test
    void canonicalAndUppercaseSpellingsLoadWithExactNamespace() throws IOException {
        SkyPackScanner.Result lower = SkyPackScanner.scan(PackResourceSource.ofMap(
                pack("assets/minecraft/optifine/sky/world0/")));
        assertEquals(1, lower.layersFor(0).size());
        assertEquals("assets/minecraft/optifine/sky/world0/sky1.properties",
                lower.layersFor(0).get(0).propertiesPath());

        // Uppercase folders and a mixed-case namespace: the directory
        // spelling is kept, so the constructed names resolve as shipped.
        SkyPackScanner.Result upper = SkyPackScanner.scan(PackResourceSource.ofMap(
                pack("ASSETS/MyNs/OPTIFINE/SKY/WORLD-1/")));
        assertEquals(1, upper.layersFor(-1).size());
        assertEquals("ASSETS/MyNs/OPTIFINE/SKY/WORLD-1/sky1.properties",
                upper.layersFor(-1).get(0).propertiesPath());
        assertEquals("ASSETS/MyNs/OPTIFINE/SKY/WORLD-1/sky1.png",
                upper.layersFor(-1).get(0).source());
    }

    @Test
    void emptyNamespaceSegmentCountsAndLoads() throws IOException {
        // Six segments with an empty namespace: split("/") kept the
        // empty interior segment, so this loaded before the scan and
        // must still load, directory spelling (double slash) included.
        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(
                pack("assets//optifine/sky/world0/")));
        assertEquals(1, result.layersFor(0).size());
        assertEquals("assets//optifine/sky/world0/sky1.properties",
                result.layersFor(0).get(0).propertiesPath());
    }

    @Test
    void wrongSegmentCountsAndEmptyFoldersStayDead() throws IOException {
        String[] dead = {
                // Seven segments and five segments.
                "assets/minecraft/optifine/sky/world0/extra/",
                "assets/minecraft/optifine/world0/",
                // Leading slash shifts every segment.
                "/assets/minecraft/optifine/sky/world0/",
                // Empty root / sky segments are segments, not skips.
                "assets/minecraft//sky/world0/",
                "assets/minecraft/optifine//world0/",
                // Near-miss folder spellings.
                "assetsx/minecraft/optifine/sky/world0/",
                "assets/minecraft/optifinee/sky/world0/",
                "assets/minecraft/optifine/skyy/world0/",
        };
        SkyPackScanner.Result result = SkyPackScanner.scan(
                PackResourceSource.ofMap(pack(dead)));
        assertTrue(result.layersFor(0).isEmpty());
        assertTrue(result.rejected().isEmpty());

        // Control: the canonical spelling of the same layout loads.
        SkyPackScanner.Result control = SkyPackScanner.scan(PackResourceSource.ofMap(
                pack("assets/minecraft/optifine/sky/world0/")));
        assertEquals(1, control.layersFor(0).size());
    }

    @Test
    void canonicalDirectoryStillWinsBothShipTwin() throws IOException {
        // Uppercase twin first: spelling rank, not enumeration order,
        // seats the canonical directory.
        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(pack(
                "ASSETS/minecraft/OPTIFINE/SKY/WORLD0/",
                "assets/minecraft/optifine/sky/world0/")));
        List<SkyLayer> dim0 = result.layersFor(0);
        assertEquals(1, dim0.size());
        assertEquals("assets/minecraft/optifine/sky/world0/sky1.properties",
                dim0.get(0).propertiesPath());
    }
}
