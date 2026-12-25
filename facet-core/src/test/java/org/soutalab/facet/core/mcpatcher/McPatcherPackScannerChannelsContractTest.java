package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors.Channel;

/**
 * The scanner iterates one cached {@code CHANNELS} array instead of
 * cloning {@code Channel.values()} inside its pack-load loops (the
 * fixed-name exactness passes, the consumed-colormap scan and the
 * declared-palette scan). The reading is unchanged: the cache holds
 * every channel in declaration order, fixed-name colormaps claim
 * exactly as before, and consumed or declared colormaps stay out of
 * the unsupported list while orphans are still reported.
 */
class McPatcherPackScannerChannelsContractTest {

    @Test
    void cachedChannelsMatchDeclarationOrder() {
        assertArrayEquals(Channel.values(), McPatcherPackScanner.CHANNELS);
        assertEquals(List.of(Channel.GRASS, Channel.FOLIAGE, Channel.WATER),
                List.of(McPatcherPackScanner.CHANNELS));
    }

    @Test
    void fixedNameColormapsClaimEveryChannel() {
        Map<Channel, String> claimed = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/mcpatcher/colormap/grass.png",
                "assets/minecraft/mcpatcher/colormap/foliage.png",
                "assets/minecraft/mcpatcher/colormap/water.png",
                "assets/minecraft/optifine/colormap/grass.png",
                "assets/minecraft/mcpatcher/colormap/custom.png"));
        assertEquals(Map.of(
                Channel.GRASS, "assets/minecraft/mcpatcher/colormap/grass.png",
                Channel.FOLIAGE, "assets/minecraft/mcpatcher/colormap/foliage.png",
                Channel.WATER, "assets/minecraft/mcpatcher/colormap/water.png"), claimed);
    }

    @Test
    void fixedNameColormapsKeepCaseAndAsciiRules() {
        Map<Channel, String> claimed = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/optifine/colormap/WATER.PNG",
                "assets/minecraft/mcpatcher/colormap/gra\u017F\u017F.png"));
        assertEquals(Map.of(
                Channel.WATER, "assets/minecraft/optifine/colormap/WATER.PNG"), claimed);
    }

    @Test
    void consumedAndDeclaredColormapsStayOutOfUnsupported() {
        List<String> paths = List.of(
                "assets/minecraft/mcpatcher/colormap/grass.png",
                "assets/minecraft/mcpatcher/colormap/custom.png",
                "assets/minecraft/mcpatcher/colormap/orphan.png");
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("grass.palette=colormap/custom.png\n"));
        List<String> unsupported = McPatcherPackScanner.unsupportedFeatures(
                paths, colors,
                List.of("assets/minecraft/mcpatcher/color.properties"));
        assertEquals(List.of(
                "unreferenced colormap PNGs (assets/minecraft/mcpatcher/colormap/) x1"),
                unsupported);
    }

    @Test
    void orphanColormapsAreStillReportedWithoutColors() {
        List<String> unsupported = McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/mcpatcher/colormap/foliage.png",
                "assets/minecraft/mcpatcher/colormap/orphan.png"));
        assertEquals(1, unsupported.size());
        assertTrue(unsupported.get(0).contains("unreferenced colormap PNGs"));
        assertTrue(unsupported.get(0).endsWith("x1"));
    }
}
