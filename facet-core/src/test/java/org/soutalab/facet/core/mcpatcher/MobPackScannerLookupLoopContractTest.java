package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Lookup resolves each enumerated variant slot to the pack's actual
 * spelling with a plain loop instead of a stream pipeline per root
 * prefix. The reading is unchanged: slot order, the pack's spelling
 * for uppercase folders, root precedence, the rules-only fallback to
 * the base texture, and the frozen variant list on the asset.
 */
class MobPackScannerLookupLoopContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};
    private static final String ZOMBIE = "assets/minecraft/textures/entity/zombie/zombie.png";

    @Test
    void variantsKeepSlotOrderAndPackSpelling() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_2.png", PNG,
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_3.png", PNG,
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_4.png", PNG)))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_2.png",
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_3.png",
                "assets/minecraft/MCPATCHER/MOB/zombie/zombie_4.png"), asset.variants());
        assertThrows(UnsupportedOperationException.class,
                () -> asset.variants().add(ZOMBIE));
    }

    @Test
    void highestRootWithVariantsStillWins() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_3.png", PNG)))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png"),
                asset.variants());
    }

    @Test
    void rulesOnlyLookupFallsBackToBaseTexture() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/mob/zombie/zombie.properties",
                "skins.1=2\nbiomes.1=desert\n".getBytes(StandardCharsets.UTF_8))))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE), asset.variants());
        assertTrue(!asset.rules().isEmpty());
    }

    @Test
    void noVariantsAndNoRulesStillReturnsNull() throws IOException {
        MobPackScanner.Index index = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/pig/pig_2.png", PNG))).index();

        assertNull(index.lookup(ZOMBIE));
        assertNull(index.lookup("assets/minecraft/textures/entity/zombie/zombie.jpg"));
    }
}
