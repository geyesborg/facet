package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Known Custom Sky keys inapplicable under a layer's profile used to drop
 * silently (#2784) — {@code biomes=} in a MCPatcher layer widened it to every
 * biome with no diagnostic. Each now warns once per layer, naming key and
 * profile; semantics stay unhonoured. Applicable keys stay warning-free.
 */
class SkyInapplicableKeyWarnContractTest {

    private static final String MC_PATH = "assets/minecraft/mcpatcher/sky/world0/sky1.properties";
    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String G5_BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    @Test
    void mcpatcherConditionKeysWarnByName() {
        SkyLayer.ParseResult result = SkyLayer.parse(
                McPatcherProperties.parse("fade=false\nweather=rain\nbiomes=plains\nheights=0-9\n"
                        + "days=0-1\ndaysLoop=2\ntransition=2\nstartFadeOut=17:00\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(List.of(
                "key 'weather' is inapplicable under MCPATCHER; ignored",
                "key 'biomes' is inapplicable under MCPATCHER; ignored",
                "key 'heights' is inapplicable under MCPATCHER; ignored",
                "key 'days' is inapplicable under MCPATCHER; ignored",
                "key 'daysLoop' is inapplicable under MCPATCHER; ignored",
                "key 'transition' is inapplicable under MCPATCHER; ignored",
                "key 'startFadeOut' is inapplicable under MCPATCHER; ignored"),
                result.warnings());
        assertTrue(result.layer().biomes().isEmpty(), "semantics stay unhonoured");
    }

    @Test
    void g5FadeWarnsByName() {
        SkyLayer.ParseResult result = SkyLayer.parse(
                McPatcherProperties.parse(G5_BASE + "fade=false\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(List.of("key 'fade' is inapplicable under OPTIFINE_G5; ignored"),
                result.warnings());
        assertTrue(result.layer().fade(), "G5 fade stays hardcoded true");
    }

    @Test
    void applicableKeysStayWarningFree() {
        SkyLayer.ParseResult mc = SkyLayer.parse(
                McPatcherProperties.parse("fade=false\nblend=color\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(mc.isValid());
        assertEquals(List.of(), mc.warnings());

        SkyLayer.ParseResult g5 = SkyLayer.parse(
                McPatcherProperties.parse(G5_BASE + "weather=clear\nbiomes=plains\ntransition=1\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(g5.isValid(), String.valueOf(g5.rejectionReason()));
        assertEquals(List.of(), g5.warnings());
    }
}
