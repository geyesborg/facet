package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@link McPatcherProperties} keeps a control pad in the value
 * (properties padding is ASCII), but the scanner then trimmed
 * {@code layer=} and {@code suffix.emissive=} with
 * {@link String#trim}, which removes every control at or below
 * space: {@code layer=<FS>cutout} drew the overlay and
 * {@code suffix.emissive=<FS>_glow} declared the suffix as
 * canonical, while an em-space pad already missed / stayed
 * invalid. Both values now trim ASCII whitespace only, so a
 * control pad degrades like any other garbled value; canonical,
 * any-case, ASCII-padded, absent, non-cutout and invalid forms
 * are unchanged.
 */
class McPatcherScannerControlPaddedValuesContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static McPatcherPackScanner.Result scanLayer(String layerLine) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/glass.properties",
                text("method=overlay_fixed\ntiles=0\nmatchBlocks=glass\n" + layerLine));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static McPatcherPackScanner.Result scanSuffix(String config) throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties", text(config),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_e.png", new byte[0]);
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void controlPaddedLayerIsNotCutout() throws IOException {
        for (String line : List.of(
                "layer=\u001ccutout\n", "layer=cutout\u001d\n", "layer=\u0001CUTOUT\n",
                "layer=\u2003cutout\n")) {
            var result = scanLayer(line);
            assertEquals(1, result.index().ctmRules().size(), line);
            assertFalse(result.index().ctmRules().get(0).cutoutOverlay(), line);
            assertEquals(1, result.unsupported().size(), line);
        }
    }

    @Test
    void canonicalAnyCaseAsciiPaddedAndAbsentLayerUnchanged() throws IOException {
        for (String line : List.of(
                "layer=cutout\n", "layer=CUTOUT_MIPPED\n", "layer= cutout \n", "")) {
            var result = scanLayer(line);
            assertTrue(result.unsupported().isEmpty(), line + result.unsupported());
            assertTrue(result.index().ctmRules().get(0).cutoutOverlay(), line);
        }
        var translucent = scanLayer("layer=translucent\n");
        assertFalse(translucent.index().ctmRules().get(0).cutoutOverlay());
        assertEquals(1, translucent.unsupported().size());
    }

    @Test
    void controlPaddedSuffixStaysDefaultAndReported() throws IOException {
        for (String config : List.of(
                "suffix.emissive=\u001c_glow\n", "suffix.emissive=_glow\u001d\n",
                "suffix.emissive=\u2003_glow\n")) {
            var result = scanSuffix(config);
            assertEquals(Map.of(
                    "assets/minecraft/textures/blocks/glowstone.png",
                            "assets/minecraft/textures/blocks/glowstone_e.png"),
                    result.index().emissiveTextures(), config);
            assertEquals(List.of(
                    "emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                    result.unsupported(), config);
        }
    }

    @Test
    void canonicalAsciiPaddedAndInvalidSuffixUnchanged() throws IOException {
        for (String config : List.of(
                "suffix.emissive=_glow\n", "suffix.emissive= _glow \n")) {
            var result = scanSuffix(config);
            assertEquals(Map.of(
                    "assets/minecraft/textures/blocks/redstone_ore.png",
                            "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                    result.index().emissiveTextures(), config);
            assertEquals(List.of(), result.unsupported(), config);
        }
        var invalid = scanSuffix("suffix.emissive=../x\n");
        assertEquals(1, invalid.unsupported().size());
    }
}
