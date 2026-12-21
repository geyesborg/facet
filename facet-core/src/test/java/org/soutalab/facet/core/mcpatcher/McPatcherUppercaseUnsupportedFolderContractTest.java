package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship the unsupported-feature folders as
 * {@code GUI/}, {@code ANIM/} or {@code LIGHTMAP/}: the folder name is
 * recognised case-insensitively, so the warn-once unsupported entry
 * fires instead of the feature being silently ignored. The label keeps
 * the pack's actual spelling, {@code assets} and the namespace stay
 * exact, supported kinds stay unreported, and lowercase packs report
 * exactly as before.
 */
class McPatcherUppercaseUnsupportedFolderContractTest {

    @Test
    void uppercaseUnsupportedFoldersAreWarned() {
        var unsupported = McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/GUI/container/inventory.png",
                "assets/minecraft/OPTIFINE/Anim/rain.properties",
                "assets/minecraft/mcpatcher/Lightmap/world0.png"));
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/GUI/) x1",
                "custom animations (assets/minecraft/OPTIFINE/Anim/) x1",
                "custom lightmap (assets/minecraft/mcpatcher/Lightmap/) x1"),
                unsupported,
                "each uppercase folder warns once, keeping its actual spelling");
    }

    @Test
    void countsAggregatePerSpellingAndLowercaseIsUnchanged() {
        var unsupported = McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/gui/a.png",
                "assets/minecraft/optifine/gui/b.png",
                "assets/minecraft/optifine/GUI/c.png"));
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/GUI/) x1",
                "custom GUI (assets/minecraft/optifine/gui/) x2"),
                unsupported,
                "the lowercase control aggregates exactly as before");
    }

    @Test
    void supportedAndWrongFoldersStayUnreported() {
        assertTrue(McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/ctm/glass.properties",
                "assets/minecraft/optifine/CTM/glass.properties",
                "assets/minecraft/optifine/guis/a.png",
                "assets/minecraft/optifine/GUI")).isEmpty(),
                "supported kinds, wrong folders and a bare folder stay silent");
        // Since #3198 the ASSETS segment folds too, so the same GUI file
        // under an uppercase ASSETS root is a recognised pack path whose
        // unsupported folder is reported, in its actual spelling.
        assertEquals(List.of("custom GUI (ASSETS/minecraft/optifine/GUI/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "ASSETS/minecraft/optifine/GUI/a.png")),
                "an uppercase ASSETS root is reported since #3198");
    }
}
