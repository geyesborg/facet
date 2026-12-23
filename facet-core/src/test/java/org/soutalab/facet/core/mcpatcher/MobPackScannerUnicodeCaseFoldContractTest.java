package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract tests for Unicode case-fold Random Entities folder
 * spellings: the folder segments are fixed ASCII words recognised in
 * any ASCII case, but {@code equalsIgnoreCase} also folds Unicode
 * case, so a long-s {@code a\u017fsets} or dotless-i {@code opt\u0131fine} /
 * {@code ent\u0131ty} loaded as the known folders instead of staying dead
 * like any other mistyped segment. Matching is ASCII-only; the
 * {@code .png}/{@code .properties} extension folds in
 * {@link RandomEntityVariants} are a separate seat.
 */
class MobPackScannerUnicodeCaseFoldContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};

    private static byte[] rules(String skins) {
        return ("skins.1=" + skins + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void unicodeFoldFolderSpellingsStayDead() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("a\u017fsets/minecraft/optifine/mob/zombie/zombie2.png", PNG),
                Map.entry("a\u017fsets/minecraft/optifine/mob/zombie/zombie.properties",
                        rules("2")),
                Map.entry("assets/minecraft/opt\u0131fine/mob/pig/pig2.png", PNG),
                Map.entry("assets/minecraft/opt\u0131fine/mob/pig/pig.properties",
                        rules("2")),
                Map.entry("assets/minecraft/optifine/random/ent\u0131ty/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/random/ent\u0131ty/cow/cow.properties",
                        rules("2"))));

        MobPackScanner.Index index = MobPackScanner.scan(source).index();
        assertNull(index.lookup("assets/minecraft/textures/entity/zombie/zombie.png"),
                "long-s assets stays dead");
        assertNull(index.lookup("assets/minecraft/textures/entity/pig/pig.png"),
                "dotless-i optifine stays dead");
        assertNull(index.lookup("assets/minecraft/textures/entity/cow/cow.png"),
                "dotless-i entity stays dead");
    }

    @Test
    void asciiFolderSpellingsInAnyCaseStillLoad() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("ASSETS/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png", PNG),
                Map.entry("ASSETS/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie.properties",
                        rules("2")),
                Map.entry("assets/minecraft/MCPATCHER/MOB/pig/pig2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow2.png", PNG)));

        MobPackScanner.Index index = MobPackScanner.scan(source).index();

        MobPackScanner.MobAsset zombie = index
                .lookup("assets/minecraft/textures/entity/zombie/zombie.png");
        assertNotNull(zombie);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/zombie/zombie.png",
                "ASSETS/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie2.png"),
                zombie.variants());
        assertEquals("ASSETS/minecraft/OPTIFINE/RANDOM/ENTITY/zombie/zombie.properties",
                zombie.propertiesPath());

        MobPackScanner.MobAsset pig = index
                .lookup("assets/minecraft/textures/entity/pig/pig.png");
        assertNotNull(pig);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/pig/pig.png",
                "assets/minecraft/MCPATCHER/MOB/pig/pig2.png"), pig.variants());

        MobPackScanner.MobAsset cow = index
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "assets/minecraft/optifine/mob/cow/cow2.png"), cow.variants());
    }
}
