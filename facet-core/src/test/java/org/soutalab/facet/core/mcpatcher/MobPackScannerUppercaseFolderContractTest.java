package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for uppercase Random Entities root/kind folders: a
 * Windows-authored pack shipping {@code OPTIFINE/RANDOM/ENTITY/...} or
 * {@code MCPATCHER/MOB/...} in a zip or on a case-sensitive filesystem
 * was silently dead, because {@link MobPackScanner} matched the folder
 * segments exactly and lookup constructed lowercase paths. The folders
 * are now recognised case-insensitively, the canonical lowercase
 * spelling wins when both ship, and lookup reports the pack's actual
 * spelling; the namespace and entity path stay exact.
 */
class MobPackScannerUppercaseFolderContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};

    private static byte[] rules(String skins) {
        return ("skins.1=" + skins + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void uppercaseRandomEntityFoldersLoadVariantsAndRules() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png", PNG),
                Map.entry("assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie3.PNG", PNG),
                Map.entry("assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie.properties",
                        rules("2")),
                // Lowercase mob root also ships: random still wins precedence.
                Map.entry("assets/minecraft/optifine/mob/zombie/zombie_2.png", PNG)));

        MobPackScanner.MobAsset zombie = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/zombie/zombie.png");
        assertNotNull(zombie);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/zombie/zombie.png",
                "assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png",
                "assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie3.PNG"),
                zombie.variants(),
                "uppercase folders load, reported in the pack's actual spelling");
        assertEquals("assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie.properties",
                zombie.propertiesPath());
        assertEquals(1, zombie.rules().entries().size());
    }

    @Test
    void uppercaseMobFoldersLoadAndCanonicalSpellingWinsBothShip() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/MCPATCHER/MOB/pig/pig_2.png", PNG),
                Map.entry("assets/minecraft/MCPATCHER/MOB/pig/pig.properties", rules("2")),
                // Both spellings of one sheet/rule: canonical lowercase wins.
                Map.entry("assets/minecraft/OPTIFINE/MOB/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/OPTIFINE/MOB/cow/cow.properties", rules("2")),
                Map.entry("assets/minecraft/optifine/mob/cow/cow.properties", rules("1"))));

        MobPackScanner.Index index = MobPackScanner.scan(source).index();

        MobPackScanner.MobAsset pig = index
                .lookup("assets/minecraft/textures/entity/pig/pig.png");
        assertNotNull(pig);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/pig/pig.png",
                "assets/minecraft/MCPATCHER/MOB/pig/pig_2.png"), pig.variants());
        assertEquals("assets/minecraft/MCPATCHER/MOB/pig/pig.properties",
                pig.propertiesPath());

        MobPackScanner.MobAsset cow = index
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "assets/minecraft/optifine/mob/cow/cow2.png"), cow.variants(),
                "canonical lowercase folders win when both spellings ship");
        assertEquals("assets/minecraft/optifine/mob/cow/cow.properties",
                cow.propertiesPath());
        assertEquals(List.of(1), cow.rules().entries().get(0).skins(),
                "the canonical rule file is the one parsed");
    }

    @Test
    void uppercaseAssetsFolderLoadsAndCanonicalSpellingWinsBothShip() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("ASSETS/minecraft/optifine/random/entity/zombie/zombie2.png", PNG),
                Map.entry("ASSETS/minecraft/optifine/random/entity/zombie/zombie.properties",
                        rules("2")),
                // Both spellings of one sheet/rule: canonical assets wins.
                Map.entry("ASSETS/minecraft/optifine/mob/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow2.png", PNG),
                Map.entry("ASSETS/minecraft/optifine/mob/cow/cow.properties", rules("2")),
                Map.entry("assets/minecraft/optifine/mob/cow/cow.properties", rules("1"))));

        MobPackScanner.Index index = MobPackScanner.scan(source).index();

        MobPackScanner.MobAsset zombie = index
                .lookup("assets/minecraft/textures/entity/zombie/zombie.png");
        assertNotNull(zombie);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/zombie/zombie.png",
                "ASSETS/minecraft/optifine/random/entity/zombie/zombie2.png"),
                zombie.variants(),
                "uppercase ASSETS loads, reported in the pack's actual spelling");
        assertEquals("ASSETS/minecraft/optifine/random/entity/zombie/zombie.properties",
                zombie.propertiesPath());
        assertEquals(1, zombie.rules().entries().size());

        MobPackScanner.MobAsset cow = index
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "assets/minecraft/optifine/mob/cow/cow2.png"), cow.variants(),
                "canonical lowercase assets wins when both spellings ship");
        assertEquals("assets/minecraft/optifine/mob/cow/cow.properties",
                cow.propertiesPath());
        assertEquals(List.of(1), cow.rules().entries().get(0).skins(),
                "the canonical rule file is the one parsed");
    }

    @Test
    void entityPathBelowKindFolderStaysExact() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                // Entity folder/stem case is not a folder-name spelling.
                Map.entry("assets/minecraft/optifine/mob/Zombie/zombie_2.png", PNG),
                Map.entry("assets/minecraft/optifine/random/zombie/zombie2.png", PNG),
                Map.entry("assets/minecraft/optifine/creeper/creeper2.png", PNG)));

        MobPackScanner.Index index = MobPackScanner.scan(source).index();
        // Scan collects every mob-layout sheet, including the Zombie one;
        // the contract is that it stays unreachable, because the entity
        // segment below the kind folder is never case-folded, so neither
        // lookup can enumerate it.
        assertNull(index.lookup("assets/minecraft/textures/entity/zombie/zombie.png"));
        assertNull(index.lookup("assets/minecraft/textures/entity/creeper/creeper.png"));
    }
}
