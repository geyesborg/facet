package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * One unreadable {@code .properties} file (read throws, e.g. a corrupt zip
 * entry) is skipped/rejected per scanner contract instead of aborting the
 * whole scan and abandoning every remaining candidate (issue #2205).
 */
class UnreadablePackFileContractTest {

    /** In-memory pack whose {@code read} throws for the given paths. */
    private static PackResourceSource throwingSource(Map<String, byte[]> files, Set<String> unreadable) {
        return new PackResourceSource() {
            @Override
            public List<String> paths() {
                return List.copyOf(files.keySet());
            }

            @Override
            public byte[] read(String path) throws IOException {
                if (unreadable.contains(path)) {
                    throw new IOException("corrupt zip entry: " + path);
                }
                byte[] bytes = files.get(path);
                return bytes == null ? null : bytes.clone();
            }
        };
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void mcPatcherScanSkipsUnreadableFileAndKeepsLaterRules() throws IOException {
        String bad = "assets/minecraft/mcpatcher/ctm/aaa.properties";
        String good = "assets/minecraft/mcpatcher/cit/zzz.properties";
        PackResourceSource source = throwingSource(Map.of(
                bad, text("method=ctm\ntiles=0-46\n"),
                good, text("type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n")),
                Set.of(bad));

        McPatcherPackScanner.Result result = McPatcherPackScanner.scan(source);

        assertEquals(List.of(bad), result.skipped());
        assertEquals(1, result.index().citRules().size());
        assertTrue(result.index().scannedProperties().contains(good));
    }

    @Test
    void mobScanSkipsUnreadableFileAndKeepsLaterRules() throws IOException {
        String bad = "assets/minecraft/optifine/mob/aaa.properties";
        PackResourceSource source = throwingSource(Map.of(
                bad, text("skins.1=2\n"),
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png", new byte[]{1, 2, 3},
                "assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                text("skins.1=2\nbiomes.1=plains\n")),
                Set.of(bad));

        MobPackScanner.Result result = MobPackScanner.scan(source);

        assertEquals(List.of(bad), result.skipped());
        assertNotNull(result.index().lookup("assets/minecraft/textures/entity/zombie/zombie.png"));
    }

    @Test
    void skyScanRejectsUnreadableLayerAndCelestialAndKeepsLaterLayers() throws IOException {
        String badLayer = "assets/minecraft/mcpatcher/sky/world0/sky1.properties";
        String goodLayer = "assets/minecraft/mcpatcher/sky/world0/sky2.properties";
        String badSun = "assets/minecraft/mcpatcher/sky/world0/sun.properties";
        PackResourceSource source = throwingSource(Map.of(
                badLayer, text("fade=false\n"),
                goodLayer, text("fade=false\n"),
                "assets/minecraft/mcpatcher/sky/world0/sky2.png", new byte[] {1},
                badSun, text("source=./custom_sun.png\n")),
                Set.of(badLayer, badSun));

        SkyPackScanner.Result result = SkyPackScanner.scan(source);

        assertEquals(1, result.layersFor(0).size());
        assertEquals(goodLayer, result.layersFor(0).get(0).propertiesPath());
        assertTrue(result.rejected().stream().anyMatch(r -> r.path().equals(badLayer)));
        assertTrue(result.rejected().stream().anyMatch(r -> r.path().equals(badSun)));
        assertTrue(result.sunByDimension().isEmpty());
    }
}
