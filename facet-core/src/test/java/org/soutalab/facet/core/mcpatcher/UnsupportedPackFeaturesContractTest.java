package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the unsupported-feature recording (#2157): known OptiFine/MCPatcher
 * pack content with no Facet consumer is reported by the scan instead of
 * silently half-applying, while supported kinds and lookalike textures
 * are never flagged.
 */
class UnsupportedPackFeaturesContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void knownUnsupportedFeaturesAreRecordedAggregatedAndSorted() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/natural.properties", text("grass=2\n"));
        pack.put("assets/minecraft/optifine/gui/container/inventory.properties", text(""));
        pack.put("assets/minecraft/optifine/gui/container/inventory.png", text(""));
        pack.put("assets/minecraft/mcpatcher/anim/clock.properties", text(""));
        pack.put("assets/minecraft/optifine/lightmap/world0.png", text(""));
        pack.put("assets/minecraft/textures/blocks/glowstone.png", text(""));
        pack.put("assets/minecraft/textures/blocks/glowstone_e.png", text(""));
        pack.put("assets/minecraft/textures/blocks/redstone_ore.png", text(""));
        pack.put("assets/minecraft/textures/blocks/redstone_ore_e.png", text(""));
        // Lookalike: no base texture beside it, must not be flagged.
        pack.put("assets/minecraft/textures/items/thing_e.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        // The *_e.png sheets beside their bases are implemented (#2158) and
        // must not be flagged; the orphan thing_e.png has no base either way.
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/gui/) x2",
                "custom animations (assets/minecraft/mcpatcher/anim/) x1",
                "custom lightmap (assets/minecraft/optifine/lightmap/) x1",
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                r.unsupported());
    }

    @Test
    void supportedKindsAreNeverFlagged() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/ctm/glass.properties",
                text("method=fixed\ntiles=0\nmatchTiles=glass\n"));
        pack.put("assets/minecraft/optifine/cit/sword.properties",
                text("type=armor\nitems=minecraft:diamond_chestplate\n"));
        pack.put("assets/minecraft/optifine/cem/zombie.jem", text("{}"));
        pack.put("assets/minecraft/optifine/sky/world0/sky1.properties", text(""));
        pack.put("assets/minecraft/optifine/random/entity/zombie/zombie2.png", text(""));
        pack.put("assets/minecraft/optifine/mob/zombie/zombie2.png", text(""));
        pack.put("assets/minecraft/optifine/font/ascii.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/optifine/color.properties", text(""));
        pack.put("pack.mcmeta", text("{}"));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
        assertEquals(1, r.index().ctmRules().size(), "supported rules still scan normally");
    }

    @Test
    void emptyPackReportsNothing() throws IOException {
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(Map.of()));
        assertTrue(r.unsupported().isEmpty());
    }
}
