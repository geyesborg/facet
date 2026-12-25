package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for {@link MobPackScanner.Result}'s and
 * {@link MobPackScanner.MobAsset}'s frozen tables.
 * <p>
 * The scanner built its result from frozen tables (skipped paths and
 * fail-closed warnings in scan order, for the caller's
 * one-warning-per-entry log lines) and the lookup handed out a frozen
 * variant list, but both public records retained the caller's tables
 * and handed them back out through their accessors. A caller keeping a
 * source table, or any holder reaching one through an accessor, could
 * add, remove or reorder a skipped path, a warning or a variant after
 * construction - and a {@code MobAsset} is cached per texture, so a
 * moved variant list would move every later resolution. The compact
 * constructors now freeze every table in the order it was built in.
 */
class MobPackScannerFrozenTablesContractTest {

    private static final String ZOMBIE =
            "assets/minecraft/textures/entity/zombie/zombie.png";
    private static final String ZOMBIE_2 =
            "assets/minecraft/optifine/random/entity/zombie/zombie2.png";
    private static final String ZOMBIE_3 =
            "assets/minecraft/optifine/random/entity/zombie/zombie3.png";

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheResult() {
        List<String> skipped = new ArrayList<>(List.of(
                "assets/minecraft/optifine/mob/aaa.properties",
                "assets/minecraft/optifine/mob/bbb.properties"));
        List<MobPackScanner.WarningEntry> warnings = new ArrayList<>(List.of(
                new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/aaa.properties", "bad skins"),
                new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/bbb.properties", "bad biomes")));

        MobPackScanner.Result result =
                new MobPackScanner.Result(MobPackScanner.Index.EMPTY, skipped, warnings);
        int hash = result.hashCode();

        skipped.clear();
        skipped.add("assets/minecraft/optifine/mob/zzz.properties");
        warnings.clear();

        assertEquals(List.of(
                "assets/minecraft/optifine/mob/aaa.properties",
                "assets/minecraft/optifine/mob/bbb.properties"), result.skipped());
        assertEquals(List.of(
                new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/aaa.properties", "bad skins"),
                new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/bbb.properties", "bad biomes")),
                result.warnings());
        assertEquals(hash, result.hashCode());
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheAsset() {
        List<String> variants = new ArrayList<>(List.of(ZOMBIE, ZOMBIE_2, ZOMBIE_3));

        MobPackScanner.MobAsset asset = new MobPackScanner.MobAsset(
                ZOMBIE, variants, MobRuleList.EMPTY,
                "assets/minecraft/optifine/random/entity/zombie/zombie.properties");
        int hash = asset.hashCode();

        variants.clear();
        variants.add(ZOMBIE);

        assertEquals(List.of(ZOMBIE, ZOMBIE_2, ZOMBIE_3), asset.variants());
        assertEquals(hash, asset.hashCode());
    }

    @Test
    void accessorTablesRefuseWrites() {
        MobPackScanner.Result result = new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY,
                new ArrayList<>(List.of("assets/minecraft/optifine/mob/aaa.properties")),
                new ArrayList<>(List.of(new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/aaa.properties", "bad skins"))));
        MobPackScanner.MobAsset asset = new MobPackScanner.MobAsset(
                ZOMBIE, new ArrayList<>(List.of(ZOMBIE, ZOMBIE_2)),
                MobRuleList.EMPTY, null);

        assertThrows(UnsupportedOperationException.class, () -> result.skipped().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> result.skipped().add("assets/minecraft/optifine/mob/zzz.properties"));
        assertThrows(UnsupportedOperationException.class, () -> result.warnings().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().add(new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/zzz.properties", "later")));
        assertThrows(UnsupportedOperationException.class, () -> asset.variants().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> asset.variants().add(ZOMBIE_3));
        assertThrows(UnsupportedOperationException.class,
                () -> asset.variants().set(0, ZOMBIE_3));
    }

    @Test
    void tablesKeepTheOrderTheyWereBuiltIn() {
        MobPackScanner.Result result = new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY,
                List.of("assets/minecraft/optifine/mob/bbb.properties",
                        "assets/minecraft/optifine/mob/aaa.properties"),
                List.of(new MobPackScanner.WarningEntry(
                                "assets/minecraft/optifine/mob/bbb.properties", "second"),
                        new MobPackScanner.WarningEntry(
                                "assets/minecraft/optifine/mob/aaa.properties", "first")));
        MobPackScanner.MobAsset asset = new MobPackScanner.MobAsset(
                ZOMBIE, List.of(ZOMBIE, ZOMBIE_3, ZOMBIE_2), MobRuleList.EMPTY, null);

        assertEquals(List.of(
                "assets/minecraft/optifine/mob/bbb.properties",
                "assets/minecraft/optifine/mob/aaa.properties"), result.skipped());
        assertEquals("second", result.warnings().get(0).warning());
        assertEquals("first", result.warnings().get(1).warning());
        assertEquals(List.of(ZOMBIE, ZOMBIE_3, ZOMBIE_2), asset.variants());
    }

    @Test
    void nullTablesAndElementsAreRefused() {
        assertThrows(NullPointerException.class, () -> new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY, null, List.of()));
        assertThrows(NullPointerException.class, () -> new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY, List.of(), null));
        assertThrows(NullPointerException.class, () -> new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY,
                Arrays.asList("assets/minecraft/optifine/mob/aaa.properties", null),
                List.of()));
        assertThrows(NullPointerException.class, () -> new MobPackScanner.Result(
                MobPackScanner.Index.EMPTY, List.of(),
                Arrays.asList(new MobPackScanner.WarningEntry(
                        "assets/minecraft/optifine/mob/aaa.properties", "bad skins"), null)));
        assertThrows(NullPointerException.class, () -> new MobPackScanner.MobAsset(
                ZOMBIE, null, MobRuleList.EMPTY, null));
        assertThrows(NullPointerException.class, () -> new MobPackScanner.MobAsset(
                ZOMBIE, Arrays.asList(ZOMBIE, null), MobRuleList.EMPTY, null));
    }

    @Test
    void scanAndLookupStillResolveWithFrozenTables() throws IOException {
        MobPackScanner.Result result = MobPackScanner.scan(PackResourceSource.ofMap(Map.of(
                ZOMBIE_2, new byte[]{1, 2, 3},
                ZOMBIE_3, new byte[]{1, 2, 3},
                "assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                "skins.1=2\nbiomes.1=plains\n".getBytes(StandardCharsets.UTF_8))));

        assertEquals(List.of(), result.skipped());
        assertEquals(List.of(), result.warnings());
        MobPackScanner.MobAsset asset = result.index().lookup(ZOMBIE);
        assertNotNull(asset);
        assertEquals(List.of(ZOMBIE, ZOMBIE_2, ZOMBIE_3), asset.variants());
        assertEquals("assets/minecraft/optifine/random/entity/zombie/zombie.properties",
                asset.propertiesPath());
        assertThrows(UnsupportedOperationException.class, () -> asset.variants().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.skipped().clear());
    }
}
