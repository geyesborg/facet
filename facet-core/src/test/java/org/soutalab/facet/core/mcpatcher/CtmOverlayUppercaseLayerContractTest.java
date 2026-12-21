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
 * The scanner compared {@code layer=} against {@code cutout} /
 * {@code cutout_mipped} exact-lowercase, so an overlay rule written
 * {@code layer=CUTOUT_MIPPED} was recorded undrawn and yielded
 * NO_TILE, while {@code BlockRenderType.fromString} recognises the
 * same layer names stripped in any case and the method/connect/faces
 * values beside it case-fold. The cutout names are now recognised
 * stripped in any case; a non-cutout layer in any case stays undrawn
 * with its original spelling in the reason.
 */
class CtmOverlayUppercaseLayerContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseCutoutLayerOverlayIsDrawn() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("upper.properties",
                        "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\nlayer=CUTOUT_MIPPED\n"),
                Map.entry("mixed.properties",
                        "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\nlayer=Cutout\n")));
        assertTrue(result.unsupported().isEmpty(), () -> "unexpected: " + result.unsupported());
        assertEquals(2, result.index().ctmRules().size());
        for (ScannedCtmRule rule : result.index().ctmRules()) {
            assertTrue(rule.cutoutOverlay(), () -> "not cutout: " + rule.propertiesPath());
        }
    }

    @Test
    void uppercaseNonCutoutLayerStaysUndrawnWithOriginalSpelling() throws IOException {
        var result = scan(Map.of("glass.properties",
                "method=overlay_fixed\ntiles=0\nmatchBlocks=glass\nlayer=TRANSLUCENT\n"));
        assertEquals(List.of("CTM overlay not drawn (assets/minecraft/mcpatcher/ctm/glass.properties:"
                + " layer=TRANSLUCENT — tinted/non-cutout overlays are not implemented)"),
                result.unsupported());
    }

    @Test
    void lowercaseAndAbsentLayerUnchanged() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("lower.properties",
                        "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\nlayer=cutout_mipped\n"),
                Map.entry("absent.properties",
                        "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\n")));
        assertTrue(result.unsupported().isEmpty(), () -> "unexpected: " + result.unsupported());
        assertEquals(2, result.index().ctmRules().size());
    }
}
