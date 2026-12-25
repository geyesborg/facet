package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SkyPackScanner.Result retained whatever tables a direct caller
 * passed: mutating the producer's maps or per-dimension layer lists
 * after construction moved the held (installed) result, and the
 * accessors handed those same mutable tables back out. scan() froze
 * its own tables, but the public record did not - unlike the sibling
 * CemPackScanner.Result. The compact constructor now freezes every
 * table, inner layer lists included, keeping producer order.
 */
class SkyResultFrozenTablesContractTest {

    private static SkyLayer scannedLayer() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String dir = "assets/minecraft/optifine/sky/world0/";
        files.put(dir + "sky1.properties",
                "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                        .getBytes(StandardCharsets.UTF_8));
        files.put(dir + "sky1.png", new byte[] {1, 2, 3});
        SkyPackScanner.Result scanned = SkyPackScanner.scan(PackResourceSource.ofMap(files));
        assertEquals(1, scanned.layersFor(0).size());
        return scanned.layersFor(0).get(0);
    }

    @Test
    void producerMutationDoesNotMoveHeldResult() throws IOException {
        SkyLayer layer = scannedLayer();
        List<SkyLayer> dimZero = new ArrayList<>(List.of(layer));
        Map<Integer, List<SkyLayer>> layers = new LinkedHashMap<>();
        layers.put(2, new ArrayList<>());
        layers.put(-1, new ArrayList<>());
        layers.put(0, dimZero);
        Map<Integer, SkyPackScanner.CelestialOverride> suns = new LinkedHashMap<>();
        suns.put(0, new SkyPackScanner.CelestialOverride(0, "sun.properties", "sun.png"));
        Map<Integer, SkyPackScanner.CelestialOverride> moons = new LinkedHashMap<>();
        List<SkyPackScanner.RejectedEntry> rejected = new ArrayList<>(
                List.of(new SkyPackScanner.RejectedEntry("a", "why")));
        List<SkyPackScanner.WarningEntry> warnings = new ArrayList<>();

        SkyPackScanner.Result result =
                new SkyPackScanner.Result(layers, suns, moons, rejected, warnings);

        // Producer keeps writing through its own tables afterwards.
        dimZero.clear();
        layers.put(7, new ArrayList<>(List.of(layer)));
        layers.remove(2);
        suns.clear();
        moons.put(0, new SkyPackScanner.CelestialOverride(0, "moon.properties", "moon.png"));
        rejected.clear();
        warnings.add(new SkyPackScanner.WarningEntry("b", "late"));

        assertEquals(List.of(2, -1, 0), List.copyOf(result.layersByDimension().keySet()));
        assertEquals(List.of(layer), result.layersFor(0));
        assertEquals(1, result.sunByDimension().size());
        assertTrue(result.moonByDimension().isEmpty());
        assertEquals(1, result.rejected().size());
        assertTrue(result.warnings().isEmpty());
    }

    @Test
    void accessorsHandOutFrozenTables() throws IOException {
        SkyLayer layer = scannedLayer();
        SkyPackScanner.Result result = new SkyPackScanner.Result(
                new LinkedHashMap<>(Map.of(0, new ArrayList<>(List.of(layer)))),
                new LinkedHashMap<>(),
                new LinkedHashMap<>(),
                new ArrayList<>(),
                new ArrayList<>());

        assertThrows(UnsupportedOperationException.class,
                () -> result.layersByDimension().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> result.layersFor(0).add(layer));
        assertThrows(UnsupportedOperationException.class,
                () -> result.sunByDimension().put(0,
                        new SkyPackScanner.CelestialOverride(0, "s", "s.png")));
        assertThrows(UnsupportedOperationException.class,
                () -> result.moonByDimension().put(0,
                        new SkyPackScanner.CelestialOverride(0, "m", "m.png")));
        assertThrows(UnsupportedOperationException.class,
                () -> result.rejected().add(new SkyPackScanner.RejectedEntry("x", "y")));
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().add(new SkyPackScanner.WarningEntry("x", "y")));
    }

    @Test
    void scanResultKeepsDimensionOrderAndLayers() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int dim : new int[] {2, -1, 0}) {
            String dir = "assets/minecraft/optifine/sky/world" + dim + "/";
            files.put(dir + "sky1.properties",
                    "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                            .getBytes(StandardCharsets.UTF_8));
            files.put(dir + "sky1.png", new byte[] {1});
        }
        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));
        assertEquals(List.of(-1, 0, 2), List.copyOf(result.layersByDimension().keySet()));
        assertEquals(1, result.layersFor(-1).size());
        assertEquals(1, result.layersFor(0).size());
        assertEquals(1, result.layersFor(2).size());
        assertThrows(UnsupportedOperationException.class,
                () -> result.layersFor(0).clear());
    }
}
