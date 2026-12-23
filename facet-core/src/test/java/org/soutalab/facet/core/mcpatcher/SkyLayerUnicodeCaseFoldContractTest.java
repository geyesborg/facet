package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Custom Sky known keys are fixed ASCII words recognised in any
 * ASCII case. Unicode case folds (long-s, dotless-i) are not
 * those keys: they warn as unknown keys and their values do not
 * land, like any other mistyped key, instead of silently naming
 * {@code source}/{@code startFadeIn}/{@code biomes}/{@code speed}.
 */
class SkyLayerUnicodeCaseFoldContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String MC_PATH = "assets/minecraft/mcpatcher/sky/world0/sky1.properties";

    @Test
    void unicodeFoldKeysWarnUnknownAndDoNotLand() {
        SkyLayer.ParseResult source = SkyLayer.parse(
                McPatcherProperties.parse("ſource=./custom.png\n"
                        + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(source.isValid(), String.valueOf(source.rejectionReason()));
        assertEquals("assets/minecraft/optifine/sky/world0/sky1.png",
                source.layer().source());
        assertEquals(List.of("unknown key 'ſource' ignored"), source.warnings());

        SkyLayer.ParseResult fade = SkyLayer.parse(
                McPatcherProperties.parse("source=./custom.png\n"
                        + "ſtartFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertFalse(fade.isValid());
        assertEquals(List.of("unknown key 'ſtartFadeIn' ignored"), fade.warnings());

        SkyLayer.ParseResult biomes = SkyLayer.parse(
                McPatcherProperties.parse("source=./custom.png\n"
                        + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                        + "bıomes=plains\nſpeed=2\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(biomes.isValid(), String.valueOf(biomes.rejectionReason()));
        assertEquals(Set.of(), biomes.layer().biomes());
        assertEquals(1.0f, biomes.layer().speed());
        assertEquals(List.of("unknown key 'bıomes' ignored",
                "unknown key 'ſpeed' ignored"), biomes.warnings());
    }

    @Test
    void asciiKeysInAnyCaseStillLand() {
        SkyLayer.ParseResult result = SkyLayer.parse(
                McPatcherProperties.parse("SOURCE=./custom.png\nSPEED=2\n"
                        + "STARTFADEIN=6:00\nENDFadeIn=7:00\nendFadeOut=18:00\n"
                        + "BIOMES=plains\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(List.of(), result.warnings());
        assertEquals(2.0f, result.layer().speed());
        assertEquals(Set.of("plains"), result.layer().biomes());

        SkyLayer.ParseResult mc = SkyLayer.parse(
                McPatcherProperties.parse("FADE=false\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(mc.isValid(), String.valueOf(mc.rejectionReason()));
        assertFalse(mc.layer().fade());
        assertEquals(List.of(), mc.warnings());
    }
}
