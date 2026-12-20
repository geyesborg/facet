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
 * A CTM overlay rule the cutout second-quad route cannot draw
 * (tintIndex/tintBlock set, or a non-cutout layer) yields NO_TILE for
 * every face. It must be recorded in {@code Result.unsupported()} naming
 * the rule and reason, so the caller warns once per reload instead of
 * the pack silently half-applying. Drawn overlays and non-overlay rules
 * carrying tint/layer keys are never reported.
 */
class CtmOverlayUndrawnWarnContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void tintedOverlayIsRecordedWithPathAndReason() throws IOException {
        var result = scan(Map.of("tinted.properties",
                "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\ntintIndex=0\n"));
        assertEquals(List.of("CTM overlay not drawn (assets/minecraft/mcpatcher/ctm/tinted.properties:"
                + " tintIndex=0 — tinted/non-cutout overlays are not implemented)"),
                result.unsupported());
        // Still undrawn: the warn half does not change selection.
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(result.index().ctmRules().get(0), 0, 0, 64, 0, 1, 0, 0, 0));
    }

    @Test
    void tintBlockAndNonCutoutLayerReasonsCombine() throws IOException {
        var result = scan(Map.of("glass.properties",
                "method=overlay_ctm\ntiles=0-46\nmatchBlocks=glass\n"
                        + "tintBlock=minecraft:grass\nlayer=translucent\n"));
        assertEquals(List.of("CTM overlay not drawn (assets/minecraft/mcpatcher/ctm/glass.properties:"
                + " tintBlock=minecraft:grass, layer=translucent"
                + " — tinted/non-cutout overlays are not implemented)"),
                result.unsupported());
    }

    @Test
    void drawnOverlayAndNonOverlayTintAreNotReported() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("drawn.properties",
                        "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\n"
                                + "tintIndex=-1\nlayer=cutout_mipped\n"),
                Map.entry("plain.properties",
                        "method=fixed\ntiles=0\nmatchBlocks=stone\ntintIndex=0\nlayer=translucent\n")));
        assertTrue(result.unsupported().isEmpty(), () -> "unexpected: " + result.unsupported());
        assertEquals(2, result.index().ctmRules().size());
    }
}
