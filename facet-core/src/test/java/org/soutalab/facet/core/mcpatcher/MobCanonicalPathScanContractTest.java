package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Contract tests for the in-place canonical mob path: the assets,
 * root and kind folders (and entity under random) canonicalise to
 * their lowercase words so two spellings of one sheet or rule file
 * dedupe and resolve across cases, while the namespace and the tail
 * below the kind folder stay verbatim. These pairs pin the canonical
 * paths the old split, lowercase and join produced.
 */
class MobCanonicalPathScanContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};

    private static byte[] rules(String skins) {
        return ("skins.1=" + skins + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void uppercaseMobFoldersDedupeWithLowercaseSpelling() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("ASSETS/minecraft/OPTIFINE/MOB/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow2.PNG", PNG),
                Map.entry("ASSETS/minecraft/OPTIFINE/MOB/cow/cow.properties", rules("2"))));

        MobPackScanner.MobAsset cow = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "assets/minecraft/optifine/mob/cow/cow2.PNG"), cow.variants(),
                "both folder spellings canonicalise to one sheet");
        assertEquals("ASSETS/minecraft/OPTIFINE/MOB/cow/cow.properties",
                cow.propertiesPath(),
                "the rule file resolves through its canonical path and "
                        + "reports the pack's actual spelling");
        assertEquals(List.of(2), cow.rules().entries().get(0).skins());
    }

    @Test
    void randomEntityFoldersCanonicaliseTogether() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png", PNG),
                Map.entry("assets/minecraft/optifine/random/entity/zombie/zombie.PROPERTIES",
                        rules("2"))));

        MobPackScanner.MobAsset zombie = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/zombie/zombie.png");
        assertNotNull(zombie);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/zombie/zombie.png",
                "assets/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png"),
                zombie.variants());
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie.PROPERTIES",
                zombie.propertiesPath());
        assertEquals(List.of(2), zombie.rules().entries().get(0).skins());
    }

    @Test
    void mcpatcherRootAndNamespaceCaseStayVerbatim() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/MyNs/MCPATCHER/MOB/pig/pig2.png", PNG),
                Map.entry("assets/MyNs/mcpatcher/mob/pig/pig2.PNG", PNG)));

        MobPackScanner.MobAsset pig = MobPackScanner.scan(source).index()
                .lookup("assets/MyNs/textures/entity/pig/pig.png");
        assertNotNull(pig);
        assertEquals(List.of(
                "assets/MyNs/textures/entity/pig/pig.png",
                "assets/MyNs/mcpatcher/mob/pig/pig2.PNG"), pig.variants(),
                "the mcpatcher root canonicalises, the namespace case does not");
    }

    @Test
    void tailBelowKindFolderStaysVerbatim() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/OPTIFINE/MOB/cow/Brown/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/Brown/cow2.PNG", PNG)));

        MobPackScanner.MobAsset cow = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/cow/Brown/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/Brown/cow.png",
                "assets/minecraft/optifine/mob/cow/Brown/cow2.PNG"), cow.variants(),
                "only the folder segments canonicalise; the tail keeps its case");
    }
}
