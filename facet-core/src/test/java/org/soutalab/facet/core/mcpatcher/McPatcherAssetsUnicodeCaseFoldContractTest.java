package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The assets top folder is a fixed ASCII spelling recognised in any
 * ASCII case ({@code ASSETS/} scans, per the uppercase-assets
 * contract), but a Unicode case fold is a mistyped segment like any
 * other: a long-s {@code aſsets/} tree stays dead instead of loading
 * CTM rules, fixed-name colormaps or unsupported-feature warnings.
 * The root/kind folders already match ASCII-only; this pins the
 * assets segment to the same rule.
 */
class McPatcherAssetsUnicodeCaseFoldContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void longSAssetsTreeStaysDead() throws IOException {
        var fold = scan(Map.of(
                "aſsets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "aſsets/minecraft/optifine/natural.properties", "stone=1\n"));
        assertEquals(0, fold.index().ctmRules().size(), fold.skipped().toString());
        assertTrue(fold.unsupported().isEmpty(), fold.unsupported().toString());

        var ascii = scan(Map.of(
                "ASSETS/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n"));
        assertEquals(1, ascii.index().ctmRules().size(), ascii.skipped().toString());
    }

    @Test
    void longSAssetsColormapStaysDeadAndCanonicalWins() {
        var foldOnly = McPatcherPackScanner.fixedNameColormaps(List.of(
                "aſsets/minecraft/optifine/colormap/water.png"));
        assertTrue(foldOnly.isEmpty(), foldOnly.toString());

        var both = McPatcherPackScanner.fixedNameColormaps(List.of(
                "aſsets/minecraft/mcpatcher/colormap/water.png",
                "ASSETS/minecraft/optifine/colormap/water.png"));
        assertEquals("ASSETS/minecraft/optifine/colormap/water.png",
                both.get(CustomColors.Channel.WATER),
                "the fold tree does not shadow the ASCII spelling");
    }
}
