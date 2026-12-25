package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code Blend.parse} runs for every sky layer on pack load. The old
 * form materialised the ASCII-trimmed copy and its
 * {@code Locale.ROOT} lower-cased copy of every blend value just to
 * switch on the eleven fixed names; the named modes are now matched
 * in place on the trimmed bounds and the trimmed string is only
 * built on the numeric/unknown path. Rulings are unchanged: ASCII
 * any-case names (color/none included, both profiles) land, while
 * long-s, dotless-i and dotted-capital-I spellings, control padding
 * and unknown words still miss through the existing handling.
 */
class SkyLayerBlendScanContractTest {

    private static final Map<String, SkyLayer.BlendMode> NAMED = Map.ofEntries(
            Map.entry("alpha", SkyLayer.BlendMode.ALPHA),
            Map.entry("add", SkyLayer.BlendMode.ADD),
            Map.entry("subtract", SkyLayer.BlendMode.SUBTRACT),
            Map.entry("multiply", SkyLayer.BlendMode.MULTIPLY),
            Map.entry("dodge", SkyLayer.BlendMode.DODGE),
            Map.entry("burn", SkyLayer.BlendMode.BURN),
            Map.entry("screen", SkyLayer.BlendMode.SCREEN),
            Map.entry("overlay", SkyLayer.BlendMode.OVERLAY),
            Map.entry("replace", SkyLayer.BlendMode.REPLACE),
            Map.entry("color", SkyLayer.BlendMode.COLOR),
            Map.entry("none", SkyLayer.BlendMode.NONE));

    @Test
    void namedModesLandInAnyAsciiCaseWithAsciiPadding() {
        for (Map.Entry<String, SkyLayer.BlendMode> e : NAMED.entrySet()) {
            for (String spelling : List.of(e.getKey(), e.getKey().toUpperCase(java.util.Locale.ROOT),
                    " \t" + e.getKey() + "\r\n")) {
                for (SkyLayer.Profile profile : SkyLayer.Profile.values()) {
                    List<String> warnings = new ArrayList<>();
                    SkyLayer.Blend blend = SkyLayer.Blend.parse(spelling, profile, warnings);
                    assertEquals(e.getValue(), blend.mode(), spelling + " / " + profile);
                    assertEquals(-1, blend.srcFactor());
                    assertEquals(-1, blend.dstFactor());
                    assertEquals(List.of(), warnings);
                }
            }
        }
        List<String> warnings = new ArrayList<>();
        assertEquals(SkyLayer.BlendMode.MULTIPLY,
                SkyLayer.Blend.parse("MuLtIpLy", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of(), warnings);
    }

    @Test
    void unicodeFoldAndControlPaddedSpellingsStillMiss() {
        for (String spelling : List.of("ſcreen", "ſubtract", "multıply", "MULTİPLY",
                "ａｄｄ", "\u001calpha", "alpha\u001c", "custom")) {
            List<String> warnings = new ArrayList<>();
            assertNull(SkyLayer.Blend.parse(spelling, SkyLayer.Profile.MCPATCHER, warnings),
                    spelling);
            assertEquals(List.of(), warnings);

            SkyLayer.Blend blend = SkyLayer.Blend.parse(
                    spelling, SkyLayer.Profile.OPTIFINE_G5, warnings);
            assertEquals(SkyLayer.BlendMode.ADD, blend.mode(), spelling);
            assertEquals(List.of("unknown blend '" + spelling + "'; falling back to add"),
                    warnings);
        }
    }

    @Test
    void numericUnknownAndBlankPathsUnchanged() {
        List<String> warnings = new ArrayList<>();
        SkyLayer.Blend custom = SkyLayer.Blend.parse(" 770 771 ", SkyLayer.Profile.MCPATCHER, warnings);
        assertEquals(SkyLayer.BlendMode.CUSTOM, custom.mode());
        assertEquals(770, custom.srcFactor());
        assertEquals(771, custom.dstFactor());
        assertEquals(List.of(), warnings);

        assertEquals(SkyLayer.BlendMode.ALPHA,
                SkyLayer.Blend.parse("770 771", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of(), warnings);

        assertEquals(SkyLayer.BlendMode.ADD,
                SkyLayer.Blend.parse("0 1", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of("blend=0 1 is a MCPatcher-only custom blend;"
                + " falling back to add in OPTIFINE_G5"), warnings);

        warnings.clear();
        assertEquals(SkyLayer.BlendMode.ADD,
                SkyLayer.Blend.parse(null, SkyLayer.Profile.MCPATCHER, warnings).mode());
        assertEquals(SkyLayer.BlendMode.ADD,
                SkyLayer.Blend.parse(" \t ", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of(), warnings);

        assertNull(SkyLayer.Blend.parse("alpha beta", SkyLayer.Profile.MCPATCHER, warnings));
        assertEquals(SkyLayer.BlendMode.ADD,
                SkyLayer.Blend.parse(" alpha beta ", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of("unknown blend 'alpha beta'; falling back to add"), warnings);
    }
}
