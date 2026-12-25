package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 129 under #1822: {@code CitArmorTextures.toResourceLocation}
 * scanned its two segment boundaries in place instead of
 * {@code split("/", 3)} on every armor layer ask. Behaviour-identical
 * pin: conversion only when the first segment is the six-letter
 * {@code assets} word in any ASCII case and a second slash exists, the
 * namespace is whatever sits between the slashes (empty included), the
 * path keeps any further slashes, and everything else keeps the
 * {@code minecraft:} fallback over the whole resolved path.
 */
class CitArmorResourceLocationScanContractTest {

    private static CitRule rule(String properties, String sourceName) {
        return CitRule.parse(McPatcherProperties.parse(properties), sourceName);
    }

    private static String mainSheet(String properties, String sourceName) {
        return CitArmorTextures.textureFor(
                rule(properties, sourceName), CitArmorTextures.LAYER_MAIN, false);
    }

    @Test
    void deepPathKeepsFurtherSlashesAndAuthorSpelling() {
        assertEquals("customns:a/b/c/diamond_layer_1.png",
                mainSheet("type=armor\ntexture=assets/customns/a/b/c/diamond\n",
                        "assets/minecraft/optifine/cit/armor/diamond.properties"));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.png",
                mainSheet("type=armor\ntexture=diamond\n",
                        "ASSETS/minecraft/optifine/cit/armor/diamond.properties"));
    }

    @Test
    void emptyNamespaceAndEmptyPathConvertExactlyAsTheSplitDid() {
        assertEquals(":diamond_layer_1.png",
                mainSheet("type=armor\ntexture=assets//diamond\n",
                        "assets/minecraft/optifine/cit/armor/diamond.properties"));
        assertEquals("minecraft:_layer_1.png",
                mainSheet("type=armor\ntexture=assets/minecraft/\n",
                        "assets/minecraft/optifine/cit/armor/diamond.properties"));
        // The named-sheet caller shares the same conversion.
        assertEquals(":custom_top.png",
                mainSheet("type=armor\ntexture.diamond_layer_1=assets//custom_top\n",
                        "assets/minecraft/optifine/cit/armor/diamond.properties"));
    }

    @Test
    void missingSecondSlashOrLongerFirstSegmentKeepsTheFallback() {
        assertEquals("minecraft:assets/diamond_layer_1.png",
                mainSheet("type=armor\ntexture=assets/diamond\n",
                        "assets/minecraft/optifine/cit/armor/diamond.properties"));
        assertEquals("minecraft:assetsx/minecraft/optifine/cit/armor/diamond_layer_1.png",
                mainSheet("type=armor\ntexture=diamond\n",
                        "assetsx/minecraft/optifine/cit/armor/diamond.properties"));
        // Slash at index 6 but a Unicode-fold spelling: still dead.
        assertEquals("minecraft:a\u017fsets/minecraft/optifine/cit/armor/diamond_layer_1.png",
                mainSheet("type=armor\ntexture=diamond\n",
                        "a\u017fsets/minecraft/optifine/cit/armor/diamond.properties"));
    }
}
