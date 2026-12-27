package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * The unsupported-folder label (gui/anim/lightmap) is matched in place
 * with the scanner's ASCII case fold instead of lower-casing a copy of
 * every pack path's folder segment. None of the three names contains
 * {@code k}, the one letter a Unicode fold can reach (Kelvin sign), so
 * the in-place match must rule exactly as the old
 * {@code toLowerCase(Locale.ROOT)} switch did — ASCII case variants
 * warn, Unicode lookalikes and neighbouring folders stay silent, and
 * the label keeps the pack's actual spelling.
 */
class McPatcherUnsupportedFolderLabelContractTest {

    /** The old lower-cased switch, kept as the oracle. */
    private static String oracleLabel(String folder) {
        return switch (folder.toLowerCase(Locale.ROOT)) {
            case "gui" -> "custom GUI";
            case "anim" -> "custom animations";
            case "lightmap" -> "custom lightmap";
            default -> null;
        };
    }

    @Test
    void folderSpellingsRuleAsTheLowerCasedSwitchDid() {
        List<String> folders = List.of(
                "gui", "GUI", "Gui", "gUi", "guI",
                "anim", "ANIM", "Anim", "aNiM",
                "lightmap", "LIGHTMAP", "LightMap", "lIgHtMaP",
                "ctm", "CTM", "cit", "mob", "sky", "random", "font",
                "guis", "gui2", "gu", "anima", "ani", "lightmaps", "lightma",
                "gu\u0131", "gu\u0130", "an\u0131m", "l\u0131ghtmap",
                "\uFF27\uFF35\uFF29", "gu\u212A", "gui\u017F", "");
        for (String folder : folders) {
            String label = oracleLabel(folder);
            List<String> expected = label == null ? List.of()
                    : List.of(label + " (assets/minecraft/optifine/" + folder + "/) x1");
            assertEquals(expected, McPatcherPackScanner.unsupportedFeatures(List.of(
                    "assets/minecraft/optifine/" + folder + "/file.png")),
                    "folder '" + folder + "' rules as the lower-cased switch did");
        }
    }

    @Test
    void countsAggregatePerActualSpelling() {
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/GUI/) x1",
                "custom GUI (assets/minecraft/optifine/gui/) x2",
                "custom animations (assets/minecraft/optifine/Anim/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/a.png",
                        "assets/minecraft/optifine/gui/sub/b.png",
                        "assets/minecraft/optifine/GUI/c.png",
                        "assets/minecraft/optifine/Anim/rain.properties")),
                "each spelling aggregates under its own label, deep files included");
    }

    @Test
    void supportedAndBareFoldersStaySilent() {
        assertTrue(McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/ctm/glass.properties",
                "assets/minecraft/optifine/cit/sword.properties",
                "assets/minecraft/optifine/GUI",
                "assets/minecraft/optifine/ANIM")).isEmpty(),
                "supported kinds and bare folders with no file stay silent");
    }

    @Test
    void sameLengthNearMissFoldersStaySilent() {
        assertTrue(McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/guo/file.png",
                "assets/minecraft/optifine/anix/file.png",
                "assets/minecraft/optifine/lightmax/file.png")).isEmpty());
    }

}
