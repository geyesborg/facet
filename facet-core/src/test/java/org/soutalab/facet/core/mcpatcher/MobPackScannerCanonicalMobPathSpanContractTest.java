package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code canonicalMobPath} runs for every scanned mob path. It used to
 * run the mob gate (its own segment-boundary scan and matches),
 * rescan the boundaries, then rebuild the path by concatenation plus
 * an extension rebuild, so the normal already-canonical spelling
 * paid two scans and a rebuild only to produce the identical string.
 * Gate and canonicalisation now share one scan: an already-canonical
 * path returns itself, and a changed path is one copy with the
 * changed same-length spans overwritten. The rulings are unchanged:
 * ASCII-only folds, so a long-s assets folder or a dotless-i root or
 * extension stays dead exactly as before, and the namespace, the
 * tail below the kind folder and trailing slashes keep the pack's
 * spelling.
 */
class MobPackScannerCanonicalMobPathSpanContractTest {

    @Test
    void alreadyCanonicalPathsReturnThemselves() {
        String mob = new String("assets/minecraft/optifine/mob/zombie/zombie_2.png");
        assertSame(mob, MobPackScanner.canonicalMobPath(mob));
        String random = new String("assets/minecraft/optifine/random/entity/zombie/zombie_2.png");
        assertSame(random, MobPackScanner.canonicalMobPath(random));
        String rule = new String("assets/minecraft/mcpatcher/mob/zombie.properties");
        assertSame(rule, MobPackScanner.canonicalMobPath(rule));
        String texture = new String("assets/minecraft/textures/block/stone.png");
        assertSame(texture, MobPackScanner.canonicalMobPath(texture));
        String shortPath = new String("pack.mcmeta");
        assertSame(shortPath, MobPackScanner.canonicalMobPath(shortPath));
        assertNull(MobPackScanner.canonicalMobPath(null));
    }

    @Test
    void differentlyCasedSegmentsCanonicalize() {
        assertEquals("assets/minecraft/optifine/mob/zombie/zombie_2.png",
                MobPackScanner.canonicalMobPath(
                        "ASSETS/minecraft/OPTIFINE/MOB/zombie/zombie_2.PNG"));
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie_2.png",
                MobPackScanner.canonicalMobPath(
                        "assets/minecraft/OptiFine/Random/Entity/zombie/zombie_2.png"));
        assertEquals("assets/minecraft/mcpatcher/mob/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "Assets/minecraft/McPatcher/Mob/zombie.PROPERTIES"));
        // The namespace and the tail keep the pack's spelling, and
        // trailing slashes survive. The extension check reads the
        // last four characters, so ".PNG//" is not an extension
        // ending and keeps its case, as before this change.
        assertEquals("assets/SomeMod/optifine/mob/Zombie/Zombie_2.PNG//",
                MobPackScanner.canonicalMobPath(
                        "ASSETS/SomeMod/OPTIFINE/MOB/Zombie/Zombie_2.PNG//"));
    }

    @Test
    void nonMobPathsOnlyCanonicalizeTheExtension() {
        assertEquals("readme.properties",
                MobPackScanner.canonicalMobPath("readme.PROPERTIES"));
        assertEquals("ASSETS/minecraft/other/mob/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "ASSETS/minecraft/other/mob/zombie.PROPERTIES"));
        // random/entity under mcpatcher is not a mob root.
        assertEquals("assets/minecraft/mcpatcher/random/entity/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "assets/minecraft/mcpatcher/random/entity/zombie.PROPERTIES"));
        assertEquals("", MobPackScanner.canonicalMobPath(""));
        assertEquals("assets/minecraft/optifine/mob",
                MobPackScanner.canonicalMobPath("assets/minecraft/optifine/mob"));
        assertEquals("assets/minecraft/optifine/mob/",
                MobPackScanner.canonicalMobPath("assets/minecraft/optifine/mob/"));
        assertEquals("assets//optifine/mob/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "assets//optifine/mob/zombie.PROPERTIES"));
    }

    @Test
    void unicodeFoldsStayDead() {
        assertEquals("a\u017fsets/minecraft/optifine/mob/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "a\u017fsets/minecraft/optifine/mob/zombie.PROPERTIES"));
        assertEquals("ASSETS/minecraft/opt\u0131fine/MOB/zombie.properties",
                MobPackScanner.canonicalMobPath(
                        "ASSETS/minecraft/opt\u0131fine/MOB/zombie.PROPERTIES"));
        assertEquals("assets/minecraft/optifine/mob/zombie.propert\u0131es",
                MobPackScanner.canonicalMobPath(
                        "assets/minecraft/optifine/mob/zombie.propert\u0131es"));
        assertEquals("assets/minecraft/optifine/mob/zombie.pn\u011f",
                MobPackScanner.canonicalMobPath(
                        "assets/minecraft/optifine/mob/zombie.pn\u011f"));
    }
}
