package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Custom Sky known keys in any case: {@code SOURCE=},
 * {@code BLEND=}, {@code STARTFADEIN=} and friends name the same
 * keys their canonical spellings do (the blend/weather/boolean
 * values already fold case, and the folders and {@code .PROPERTIES}
 * extension around this file already accept any case), instead of
 * reading as defaults, rejecting a G5 layer for missing fade
 * times, and warning as unknown keys. The exact canonical
 * spelling wins when both ship; garbled values, unknown keys and
 * profile-inapplicable keys keep their handling.
 */
class SkyUppercaseKeysContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String MC_PATH = "assets/minecraft/mcpatcher/sky/world0/sky1.properties";

    @Test
    void uppercaseG5KeysParseAndAreHonoured() {
        SkyLayer.ParseResult result = SkyLayer.parse(McPatcherProperties.parse(
                "SOURCE=./custom.png\nBLEND=screen\nROTATE=false\nSPEED=2\n"
                        + "STARTFADEIN=6:00\nENDFADEIN=7:00\nSTARTFADEOUT=17:00\nENDFADEOUT=18:00\n"
                        + "WEATHER=rain\nBIOMES=plains\nHEIGHTS=0-255\nDAYS=0-7\nDAYSLOOP=4\nTRANSITION=2\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(List.of(), result.warnings());
        SkyLayer layer = result.layer();
        assertEquals("assets/minecraft/optifine/sky/world0/custom.png", layer.source());
        assertEquals(SkyLayer.BlendMode.SCREEN, layer.blend().mode());
        assertFalse(layer.rotate());
        assertEquals(2.0f, layer.speed());
        assertEquals(0, layer.startFadeInTicks());
        assertEquals(1000, layer.endFadeInTicks());
        assertEquals(11000, layer.startFadeOutTicks());
        assertEquals(12000, layer.endFadeOutTicks());
        assertEquals(Set.of(SkyLayer.Weather.RAIN), layer.weather());
        assertEquals(Set.of("plains"), layer.biomes());
        assertEquals(1, layer.heights().size());
        assertEquals(1, layer.days().size());
        assertEquals(4, layer.daysLoop());
        assertEquals(2.0f, layer.transitionSeconds());
    }

    @Test
    void exactCanonicalSpellingWinsWhenBothShip() {
        SkyLayer.ParseResult result = SkyLayer.parse(McPatcherProperties.parse(
                "blend=add\nBLEND=screen\nSOURCE=./upper.png\nsource=./lower.png\n"
                        + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(SkyLayer.BlendMode.ADD, result.layer().blend().mode());
        assertEquals("assets/minecraft/optifine/sky/world0/lower.png", result.layer().source());
    }

    @Test
    void uppercaseInapplicableUnknownAndGarbledKeepTheirHandling() {
        SkyLayer.ParseResult mc = SkyLayer.parse(
                McPatcherProperties.parse("FADE=false\nWEATHER=rain\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(mc.isValid(), String.valueOf(mc.rejectionReason()));
        assertFalse(mc.layer().fade());
        assertEquals(List.of("key 'WEATHER' is inapplicable under MCPATCHER; ignored"),
                mc.warnings());

        SkyLayer.ParseResult g5 = SkyLayer.parse(McPatcherProperties.parse(
                "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\nFADE=false\nBIOME=plains\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(g5.isValid(), String.valueOf(g5.rejectionReason()));
        assertEquals(List.of("key 'FADE' is inapplicable under OPTIFINE_G5; ignored",
                "unknown key 'BIOME' ignored"), g5.warnings());

        SkyLayer.ParseResult garbled = SkyLayer.parse(
                McPatcherProperties.parse("FADE=false\nBLEND=bogus\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertFalse(garbled.isValid());
        assertTrue(garbled.rejectionReason().contains("bogus"), garbled.rejectionReason());
    }

    @Test
    void scannerHonoursUppercaseSourceForLayerAndCelestial() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String optifine = "assets/minecraft/optifine/sky/world0/";
        files.put(optifine + "sky1.properties",
                ("SOURCE=./custom.png\nSTARTFADEIN=6:00\nENDFADEIN=7:00\nENDFADEOUT=18:00\n")
                        .getBytes(StandardCharsets.UTF_8));
        files.put(optifine + "custom.png", new byte[] {1});
        String mcpatcher = "assets/minecraft/mcpatcher/sky/world0/";
        files.put(mcpatcher + "sky1.properties",
                "FADE=false\n".getBytes(StandardCharsets.UTF_8));
        files.put(mcpatcher + "sky1.png", new byte[] {1});
        files.put(mcpatcher + "sun.properties",
                "SOURCE=./custom_sun.png\n".getBytes(StandardCharsets.UTF_8));
        files.put(mcpatcher + "custom_sun.png", new byte[] {1});

        SkyPackScanner.Result result = SkyPackScanner.scan(PackResourceSource.ofMap(files));

        assertEquals(2, result.layersFor(0).size());
        assertTrue(result.layersFor(0).stream()
                .anyMatch(layer -> layer.source().equals(optifine + "custom.png")));
        assertNotNull(result.sunByDimension().get(0));
        assertEquals(mcpatcher + "custom_sun.png",
                result.sunByDimension().get(0).sourceTexture());
    }
}
