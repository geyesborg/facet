package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Random Entities pack split across roots (rules in one root, numbered
 * PNGs in another, as happens mid-OptiFine-migration) must keep both
 * halves: variants and rules resolve independently, each from the
 * highest root that provides it. Whole-root lookup returned the first
 * root with either half and silently dropped the other. Every case runs
 * the production scanner and lookup.
 */
class MobPackScannerMixedRootContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};
    private static final String ZOMBIE = "assets/minecraft/textures/entity/zombie/zombie.png";

    private static byte[] props(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void rulesInHighRootCombineWithVariantsInLowRoot() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                props("skins.1=2\nbiomes.1=desert\n"),
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_3.png", PNG)))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png",
                "assets/minecraft/mcpatcher/mob/zombie/zombie_3.png"), asset.variants());
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                asset.propertiesPath());
        assertEquals(1, asset.rules().entries().size());
        assertEquals(List.of(2), asset.rules().entries().get(0).skins());
        assertEquals("assets/minecraft/mcpatcher/mob/zombie/zombie_2.png",
                RandomEntityResolver.resolveWithSeed(
                        0, asset.baseTexturePath(), asset.variants(), asset.rules(), 0, 64, 0, "desert"),
                "skin 2 from the low root is reachable through the high root's rule");
        assertEquals(ZOMBIE,
                RandomEntityResolver.resolveWithSeed(
                        0, asset.baseTexturePath(), asset.variants(), asset.rules(), 0, 64, 0, "plains"));
    }

    @Test
    void variantsInHighRootCombineWithRulesInLowRoot() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png", PNG,
                "assets/minecraft/optifine/random/entity/zombie/zombie3.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                props("skins.1=3\nbiomes.1=desert\n"))))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png",
                "assets/minecraft/optifine/random/entity/zombie/zombie3.png"), asset.variants());
        assertEquals("assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                asset.propertiesPath());
        assertFalse(asset.rules().isEmpty(), "low-root rules apply instead of uniform selection");
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie3.png",
                RandomEntityResolver.resolveWithSeed(
                        0, asset.baseTexturePath(), asset.variants(), asset.rules(), 0, 64, 0, "desert"));
        assertEquals(ZOMBIE,
                RandomEntityResolver.resolveWithSeed(
                        1, asset.baseTexturePath(), asset.variants(), asset.rules(), 0, 64, 0, "plains"),
                "outside the rule's biome the base texture wins, not a uniform pick");
    }

    @Test
    void completeHighRootStillShadowsLowerRoots() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png", PNG,
                "assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                props("skins.1=2\nbiomes.1=plains\n"),
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_3.png", PNG,
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                props("skins.1=3\nbiomes.1=desert\n"))))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png"), asset.variants(),
                "variant lists are not merged across roots");
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                asset.propertiesPath());
        assertEquals(List.of(2), asset.rules().entries().get(0).skins());
    }

    @Test
    void emptyPropertiesInVariantRootDoesNotShadowLowerRules() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/mob/zombie/zombie2.png", PNG,
                "assets/minecraft/optifine/mob/zombie/zombie.properties", props("# no rules\n"),
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                props("skins.1=2\nbiomes.1=desert\n"))))
                .index().lookup(ZOMBIE);

        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/optifine/mob/zombie/zombie2.png"), asset.variants());
        assertEquals("assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                asset.propertiesPath());
        assertFalse(asset.rules().isEmpty());
    }

    @Test
    void uppercasePropertiesExtensionRulesAreConsumed() throws IOException {
        MobPackScanner.MobAsset asset = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/random/entity/zombie/zombie.PROPERTIES",
                props("skins.1=2\nbiomes.1=desert\n"),
                "assets/minecraft/optifine/random/entity/zombie/zombie2.png", PNG)))
                .index().lookup(ZOMBIE);

        assertNotNull(asset, "uppercase-extension rule file is not silently dead");
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie.PROPERTIES",
                asset.propertiesPath(), "the asset reports the pack's actual spelling");
        assertEquals(List.of(2), asset.rules().entries().get(0).skins());

        MobPackScanner.MobAsset mixed = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/zombie/zombie.Properties",
                props("skins.1=3\n"))))
                .index().lookup(ZOMBIE);
        assertNotNull(mixed, "mixed-case extension is consumed too");
        assertEquals(List.of(3), mixed.rules().entries().get(0).skins());

        MobPackScanner.MobAsset both = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                props("skins.1=2\n"),
                "assets/minecraft/mcpatcher/mob/zombie/zombie.PROPERTIES",
                props("skins.1=3\n"))))
                .index().lookup(ZOMBIE);
        assertNotNull(both);
        assertEquals("assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                both.propertiesPath(), "lowercase spelling wins when both ship");
        assertEquals(List.of(2), both.rules().entries().get(0).skins(),
                "the uppercase twin is not a second rule file");
    }

    @Test
    void singleHalfAssetsKeepTheirShape() throws IOException {
        MobPackScanner.MobAsset rulesOnly = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                props("skins.1=1\n"))))
                .index().lookup(ZOMBIE);
        assertNotNull(rulesOnly);
        assertEquals(List.of(ZOMBIE), rulesOnly.variants());
        assertFalse(rulesOnly.rules().isEmpty());

        MobPackScanner.MobAsset variantsOnly = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG)))
                .index().lookup(ZOMBIE);
        assertNotNull(variantsOnly);
        assertEquals(List.of(ZOMBIE,
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png"), variantsOnly.variants());
        assertTrue(variantsOnly.rules().isEmpty());
        assertNull(variantsOnly.propertiesPath());

        assertNull(MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/mcpatcher/mob/zombie/zombie.properties", props("# no rules\n"))))
                .index().lookup(ZOMBIE),
                "an empty properties file alone is still no asset");
    }
}
