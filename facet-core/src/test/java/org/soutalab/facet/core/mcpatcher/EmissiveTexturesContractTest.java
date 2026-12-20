package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the emissive pairing rule (#2158): a {@code *_e.png} sheet pairs
 * with its base texture only when the pack ships both, the scanner
 * carries the pairs on the index, and paired sheets are no longer
 * reported as an unsupported feature.
 */
class EmissiveTexturesContractTest {

    @Test
    void pairsOnlyWhenTheBaseShipsBesideTheSheet() {
        Map<String, String> pairs = EmissiveTextures.pairs(Set.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                "assets/minecraft/textures/blocks/glowstone_e.png",
                "assets/minecraft/textures/items/thing_e.png",
                "assets/minecraft/optifine/ctm/glass/0.png",
                "assets/minecraft/optifine/ctm/glass/0_e.png",
                "pack.mcmeta"));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                        "assets/minecraft/textures/blocks/glowstone_e.png",
                "assets/minecraft/optifine/ctm/glass/0.png",
                        "assets/minecraft/optifine/ctm/glass/0_e.png"),
                pairs);
    }

    @Test
    void pairsFromAListMatchTheSetResultAtPackScale() {
        // The scanner passes a List; pairing must not depend on the
        // collection type, and orphans/duplicates change nothing.
        List<String> paths = new ArrayList<>();
        Map<String, String> expected = new TreeMap<>();
        for (int i = 0; i < 2000; i++) {
            String base = "assets/minecraft/textures/blocks/block" + i + ".png";
            paths.add(base);
            if (i % 2 == 0) {
                paths.add("assets/minecraft/textures/blocks/block" + i + "_e.png");
                expected.put(base, "assets/minecraft/textures/blocks/block" + i + "_e.png");
            }
        }
        paths.add("assets/minecraft/textures/blocks/orphan_e.png");
        paths.add(paths.get(1));
        assertEquals(expected, EmissiveTextures.pairs(paths));
        assertEquals(expected, EmissiveTextures.pairs(Set.copyOf(paths)));
    }

    @Test
    void pathFormsRoundTripAndRefuseNonSheets() {
        assertEquals("a/b/ore_e.png", EmissiveTextures.emissivePathFor("a/b/ore.png"));
        assertEquals("a/b/ore.png", EmissiveTextures.basePathFor("a/b/ore_e.png"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore_e.png"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore.txt"));
        assertNull(EmissiveTextures.basePathFor("a/b/ore.png"));
        assertTrue(EmissiveTextures.isEmissivePath("a/b/ore_e.png"));
    }

    @Test
    void scannerCarriesPairsOnTheIndex() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0],
                "assets/minecraft/textures/blocks/stone.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_e.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void emissivePropertiesConfigStaysReportedAsUnsupported() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties",
                "suffix.emissive=_e\n".getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(List.of("emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                r.unsupported());
    }
}
