package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The both-spellings rank used to run the mob-path gate (its own
 * scalar boundary walk and case-insensitive segment matches) and
 * then walk the same boundaries again to score the exact-lowercase
 * segments. One fused scan now interleaves the indexOf boundary
 * search with the segment rulings, dispatching root and kind by
 * segment length and reusing each exact match for the score. The
 * rulings are unchanged: every exact-lowercase folder segment
 * (assets, root, kind, entity under random) counts on its own, an
 * exact-lowercase extension counts less than any one folder, and
 * equal ranks keep the first spelling in path order.
 */
class MobSpellingRankFusedScanContractTest {

    private static final byte[] PNG = new byte[]{1, 2, 3};

    private static byte[] rules(String skins) {
        return ("skins.1=" + skins + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void assetsSegmentCountsOnItsOwn() throws IOException {
        // Exact assets (+2) ties exact mob (+2), so path order keeps
        // the ASSETS spelling; if the assets segment stopped
        // counting, the exact-mob spelling would win instead.
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("ASSETS/minecraft/optifine/mob/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/MOB/cow/cow2.png", PNG),
                Map.entry("assets/minecraft/optifine/mob/cow/cow.properties", rules("1"))));

        MobPackScanner.MobAsset cow = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/cow/cow.png");
        assertNotNull(cow);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/cow/cow.png",
                "ASSETS/minecraft/optifine/mob/cow/cow2.png"), cow.variants(),
                "exact assets ties exact mob, so path order decides");
    }

    @Test
    void mcpatcherRootAndExtensionRulingsUnchanged() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.ofEntries(
                Map.entry("assets/minecraft/MCPATCHER/MOB/pig/pig2.png", PNG),
                Map.entry("assets/minecraft/mcpatcher/mob/pig/pig2.PNG", PNG),
                Map.entry("assets/minecraft/MCPATCHER/mob/pig/pig.properties", rules("2")),
                Map.entry("assets/minecraft/mcpatcher/MOB/pig/pig.PROPERTIES", rules("1"))));

        MobPackScanner.MobAsset pig = MobPackScanner.scan(source).index()
                .lookup("assets/minecraft/textures/entity/pig/pig.png");
        assertNotNull(pig);
        assertEquals(List.of(
                "assets/minecraft/textures/entity/pig/pig.png",
                "assets/minecraft/mcpatcher/mob/pig/pig2.PNG"), pig.variants(),
                "lowercase mcpatcher folders beat a lowercase extension");
        // Exact root alone ties exact kind alone; path order keeps
        // the MCPATCHER/mob spelling, whose rules say skins.1=2.
        assertEquals(List.of(2), pig.rules().entries().get(0).skins());
    }

    @Test
    void rankIsOneFusedScan() throws IOException {
        // Second-round seat 159: the rank interleaves the boundary
        // search with the segment rulings instead of running the
        // gate and then rescanning. Structural pin, labelled as
        // such: the double scan is not observable from the rank.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/MobPackScanner.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("int s0 = path.indexOf('/');"),
                "the rank must find segment boundaries with indexOf");
        assertTrue(!source.contains("if (!isMobAssetPath(path)) {\n            return rank;"),
                "the rank must not run the gate and then rescan");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
