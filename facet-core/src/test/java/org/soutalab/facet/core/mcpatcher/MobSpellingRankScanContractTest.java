package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Contract tests for the both-spellings rank scan: exact lowercase
 * folders outrank an exact lowercase extension, each folder segment
 * (assets, root, kind, and entity under random) counts on its own,
 * and equal ranks keep the first spelling in path order. The rank is
 * scanned in place on segment bounds; these pairs pin the ordering
 * the old split-and-lowercase rank produced.
 */
class MobSpellingRankScanContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};

    private static byte[] rules(String skins) {
        return ("skins.1=" + skins + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void lowercaseFoldersOutrankLowercaseExtension() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/OPTIFINE/MOB/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow2.PNG", PNG),
                Map.entry("assets/minecraft/OPTIFINE/MOB/cow/cow.properties", rules("2")),
                Map.entry("assets/minecraft/optifine/mob/cow/cow.PROPERTIES", rules("1"))));

        MobPackScanner.MobAsset cow = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "assets/minecraft/optifine/mob/cow/cow2.PNG"), cow.variants(),
                "lowercase folders beat a lowercase extension");
        assertEquals("assets/minecraft/optifine/mob/cow/cow.PROPERTIES",
                cow.propertiesPath());
        assertEquals(List.of(1), cow.rules().entries().get(0).skins());
    }

    @Test
    void randomAndEntitySegmentsEachCount() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/optifine/RANDOM/ENTITY/zombie/zombie2.png", PNG),
                Map.entry("assets/minecraft/optifine/random/ENTITY/zombie/zombie2.png", PNG),
                Map.entry("assets/minecraft/optifine/RANDOM/entity/zombie/zombie3.png", PNG),
                Map.entry("assets/minecraft/optifine/random/entity/zombie/zombie3.png", PNG),
                Map.entry("assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                        rules("2"))));

        MobPackScanner.MobAsset zombie = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/zombie/zombie.png");
        assertNotNull(zombie);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/zombie/zombie.png",
                "assets/minecraft/optifine/random/ENTITY/zombie/zombie2.png",
                "assets/minecraft/optifine/random/entity/zombie/zombie3.png"),
                zombie.variants(),
                "lowercase random outranks uppercase RANDOM even with ENTITY, "
                        + "and the fully lowercase spelling beats RANDOM/entity");
    }

    @Test
    void equalRanksKeepFirstSpellingInPathOrder() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/optifine/MOB/pig/pig2.png", PNG),
                Map.entry("assets/minecraft/OPTIFINE/mob/pig/pig2.png", PNG),
                Map.entry("assets/minecraft/OPTIFINE/mob/pig/pig.properties", rules("2"))));

        MobPackScanner.MobAsset pig = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/pig/pig.png");
        assertNotNull(pig);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/pig/pig.png",
                "assets/minecraft/OPTIFINE/mob/pig/pig2.png"), pig.variants(),
                "root-only and kind-only lowercase tie, so path order decides");
    }
}
