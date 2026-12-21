package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the emissive pairing rule (#2158): a {@code *_e.png} sheet pairs
 * with its base texture only when the pack ships both, the scanner
 * carries the pairs on the index, and paired sheets are no longer
 * reported as an unsupported feature. Also pins the custom suffix
 * (#2605): a valid {@code suffix.emissive} replaces {@code _e} and
 * leaves the unsupported list; an invalid one keeps both. An empty or
 * comment-only config declares nothing and stays silent (#3124).
 */
class EmissiveTexturesContractTest {

    @Test
    void pairsOnlyWhenTheBaseShipsBesideTheSheet() {
        Map<String, String> pairs = EmissiveTextures.pairs(Set.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                "assets/minecraft/textures/blocks/glowstone_e.png",
                "assets/minecraft/textures/items/thing_e.png",
                "assets/minecraft/optifine/ctm/glass/0.png",
                "assets/minecraft/optifine/ctm/glass/0_e.png",
                "pack.mcmeta"));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                        "assets/minecraft/textures/blocks/glowstone_e.png",
                "assets/minecraft/optifine/ctm/glass/0.png",
                        "assets/minecraft/optifine/ctm/glass/0_e.png"),
                pairs);
    }

    @Test
    void pairsFromAListMatchTheSetResultAtPackScale() {
        // The scanner passes a List; pairing must not depend on the
        // collection type, and orphans/duplicates change nothing.
        List<String> paths = new ArrayList<>();
        Map<String, String> expected = new TreeMap<>();
        for (int i = 0; i < 2000; i++) {
            String base = "assets/minecraft/textures/blocks/block" + i + ".png";
            paths.add(base);
            if (i % 2 == 0) {
                paths.add("assets/minecraft/textures/blocks/block" + i + "_e.png");
                expected.put(base, "assets/minecraft/textures/blocks/block" + i + "_e.png");
            }
        }
        paths.add("assets/minecraft/textures/blocks/orphan_e.png");
        paths.add(paths.get(1));
        assertEquals(expected, EmissiveTextures.pairs(paths));
        assertEquals(expected, EmissiveTextures.pairs(Set.copyOf(paths)));
    }

    @Test
    void pathFormsRoundTripAndRefuseNonSheets() {
        assertEquals("a/b/ore_e.png", EmissiveTextures.emissivePathFor("a/b/ore.png"));
        assertEquals("a/b/ore.png", EmissiveTextures.basePathFor("a/b/ore_e.png"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore_e.png"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore.txt"));
        assertNull(EmissiveTextures.basePathFor("a/b/ore.png"));
        assertTrue(EmissiveTextures.isEmissivePath("a/b/ore_e.png"));
    }

    @Test
    void uppercasePngExtensionPairsWithAuthorSpellingKept() {
        // A Windows-authored pack may ship .PNG; both paths reach pairs()
        // in the scanner listing, so the extension is recognised
        // case-insensitively and derived paths keep the author's spelling.
        assertTrue(EmissiveTextures.isEmissivePath("a/b/ore_e.PNG"));
        assertEquals("a/b/ore_e.PNG", EmissiveTextures.emissivePathFor("a/b/ore.PNG"));
        assertEquals("a/b/ore.PNG", EmissiveTextures.basePathFor("a/b/ore_e.PNG"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore_e.PNG"));
        assertEquals(Map.of("a/b/ore.PNG", "a/b/ore_e.PNG"),
                EmissiveTextures.pairs(Set.of("a/b/ore.PNG", "a/b/ore_e.PNG")));
        // Mixed extension spellings do not pair: the derived base name
        // must name a file the pack actually ships.
        assertEquals(Map.of(),
                EmissiveTextures.pairs(Set.of("a/b/ore.png", "a/b/ore_e.PNG")));
        // Custom suffix under an uppercase extension, and orphan refusal.
        assertEquals(Map.of("a/b/ore.PNG", "a/b/ore_glow.PNG"),
                EmissiveTextures.pairs(Set.of("a/b/ore.PNG", "a/b/ore_glow.PNG"), "_glow"));
        assertEquals(Map.of(),
                EmissiveTextures.pairs(Set.of("a/b/orphan_e.PNG")));
    }

    @Test
    void scannerCarriesPairsOnTheIndex() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0],
                "assets/minecraft/textures/blocks/stone.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_e.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void customSuffixPairsAndLeavesUnsupportedList() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties", text("suffix.emissive=_glow\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                // Orphan custom sheet: no base beside it, never pairs.
                "assets/minecraft/textures/blocks/orphan_glow.png", new byte[0],
                // Default sheet beside its base: the custom suffix replaces
                // _e for this pack, so this one no longer pairs.
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_e.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void explicitDefaultSuffixIsHonoured() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties", text("suffix.emissive=_e\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_e.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void invalidSuffixKeepsDefaultPairingAndUnsupportedEntry() throws IOException {
        for (String declared : List.of("", "../x", "../_glow", "_glow.png", "_g low", "_glow/glow",
                "_glowglowglowglow1")) {
            Map<String, byte[]> pack = Map.of(
                    "assets/minecraft/optifine/emissive.properties",
                    text("suffix.emissive=" + declared + "\n"),
                    "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                    "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0],
                    "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0]);
            McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
            assertEquals(Map.of(
                    "assets/minecraft/textures/blocks/redstone_ore.png",
                            "assets/minecraft/textures/blocks/redstone_ore_e.png"),
                    r.index().emissiveTextures(), "declared: '" + declared + "'");
            assertEquals(List.of(
                    "emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                    r.unsupported(), "declared: '" + declared + "'");
        }
    }

    @Test
    void emptyOrCommentOnlyConfigKeepsDefaultPairingAndStaysSilent() throws IOException {
        // A config that declares nothing asks for nothing Facet does not
        // implement, so it must not warn as unsupported (#3124). This is
        // distinct from a declared-but-invalid suffix, pinned above.
        for (String declared : List.of("", "# nothing declared\n", "! nothing declared\n\n")) {
            Map<String, byte[]> pack = Map.of(
                    "assets/minecraft/optifine/emissive.properties", text(declared),
                    "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                    "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0]);
            McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
            assertEquals(Map.of(
                    "assets/minecraft/textures/blocks/redstone_ore.png",
                            "assets/minecraft/textures/blocks/redstone_ore_e.png"),
                    r.index().emissiveTextures(), "declared: '" + declared + "'");
            assertEquals(List.of(), r.unsupported(), "declared: '" + declared + "'");
        }
    }

    @Test
    void unknownKeyWithoutSuffixStaysReported() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties", text("suffix.other=_x\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_e.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, r.index().emissiveTextures().size());
        assertEquals(List.of("emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                r.unsupported());
    }

    @Test
    void unknownKeysStayReportedWhileSuffixApplies() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties",
                text("suffix.emissive=_glow\nsuffix.other=_x\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, r.index().emissiveTextures().size());
        assertEquals(List.of("emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                r.unsupported());
    }

    @Test
    void mcpatcherRootShadowsOptifineConfig() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/mcpatcher/emissive.properties", text("suffix.emissive=_glow\n"),
                "assets/minecraft/optifine/emissive.properties", text("suffix.emissive=_shine\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_shine.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void suffixValidationAndPathForms() {
        assertTrue(EmissiveTextures.validSuffix("_e"));
        assertTrue(EmissiveTextures.validSuffix("-glow2"));
        assertFalse(EmissiveTextures.validSuffix(null));
        assertFalse(EmissiveTextures.validSuffix(""));
        assertFalse(EmissiveTextures.validSuffix("_glow.png"));
        assertFalse(EmissiveTextures.validSuffix("a/b"));
        assertEquals("a/b/ore_glow.png", EmissiveTextures.emissivePathFor("a/b/ore.png", "_glow"));
        assertEquals("a/b/ore.png", EmissiveTextures.basePathFor("a/b/ore_glow.png", "_glow"));
        assertNull(EmissiveTextures.emissivePathFor("a/b/ore_glow.png", "_glow"));
        // A sheet whose stem is only the suffix has no base to pair with.
        assertNull(EmissiveTextures.basePathFor("a/b/_glow.png", "_glow"));
        assertNull(EmissiveTextures.basePathFor("_e.png"));
        assertEquals(Map.of(), EmissiveTextures.pairs(
                Set.of("a/ore.png", "a/ore_glow.png"), "../_glow"));
    }
}
