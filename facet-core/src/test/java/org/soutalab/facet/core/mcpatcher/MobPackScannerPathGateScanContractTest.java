package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for the mob-layout path gate scanning segment
 * boundaries in place instead of {@code split("/")}: the gate runs
 * for every path in the pack at scan time, and the ruling must stay
 * the split's — segment i is the run between the i-th and (i+1)-th
 * '/', trailing empty segments drop out of the count (so an empty
 * fifth segment counts only when a sixth follows), the assets/root/
 * kind folders match ASCII case-insensitively, and the namespace
 * segment must be non-empty. Accepted {@code .properties} paths are
 * observed through {@code skipped()}: the fixture source lists the
 * paths but reads none of them, so every accepted rule file lands
 * there and every rejected path does not.
 */
class MobPackScannerPathGateScanContractTest {

    private static List<String> acceptedRulePaths(List<String> paths) throws IOException {
        PackResourceSource source = new PackResourceSource() {
            @Override
            public List<String> paths() {
                return paths;
            }

            @Override
            public byte[] read(String path) {
                return null;
            }
        };
        return MobPackScanner.scan(source).skipped();
    }

    @Test
    void mobAndRandomLayoutsAcceptedInAnyAsciiFolderCase() throws IOException {
        List<String> accepted = List.of(
                "assets/minecraft/optifine/mob/pig.properties",
                "assets/minecraft/mcpatcher/mob/pig.properties",
                "assets/minecraft/optifine/random/entity/pig.properties",
                "ASSETS/Minecraft/OPTIFINE/MOB/pig.properties",
                "assets/minecraft/optifine/random/entity/sub/pig.properties",
                // An empty segment below the kind folder still counts
                // toward the segment total, as it did under split.
                "assets/minecraft/optifine/mob//pig.properties",
                "assets/minecraft/optifine/random/entity//pig.properties",
                "assets/minecraft/optifine/mob/.properties");
        List<String> sorted = new ArrayList<>(accepted);
        Collections.sort(sorted);
        assertEquals(sorted, acceptedRulePaths(accepted),
                "scan reports accepted rule files in sorted path order");
    }

    @Test
    void nearMissLayoutsStayRejected() throws IOException {
        List<String> rejected = List.of(
                // Too few segments once trailing empties drop.
                "assets/minecraft/optifine/mob.properties",
                "assets/minecraft/optifine/random/entity.properties",
                "assets/minecraft/optifine/random/pig.properties",
                // Empty namespace segment.
                "assets//optifine/mob/pig.properties",
                // Folder names must be whole segments.
                "xassets/minecraft/optifine/mob/pig.properties",
                "assets/minecraft/optifine/mobx/pig.properties",
                "assets/minecraft/optifine//pig.properties",
                "assets/minecraft/optifine/random/entityx/pig.properties",
                // Leading slash shifts every segment.
                "/assets/minecraft/optifine/mob/pig.properties",
                // ASCII-only fold: long-s is not an 's' spelling.
                "aſsets/minecraft/optifine/mob/pig.properties",
                "assets/minecraft/optifine/mob/pig.txt");
        assertEquals(List.of(), acceptedRulePaths(rejected));
    }
}
