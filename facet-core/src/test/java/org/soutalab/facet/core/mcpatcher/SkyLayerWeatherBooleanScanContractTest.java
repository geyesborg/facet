package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@code weather=} tokens and the {@code rotate=}/{@code fade=}
 * booleans run for every sky layer on pack load. The old forms
 * lower-cased a copy of every weather token, and materialised the
 * ASCII-trimmed copy plus its {@code Locale.ROOT} lower-cased copy
 * of every boolean value, just to switch on the fixed spellings;
 * both now match in place. Rulings are unchanged: ASCII any-case
 * spellings land, while long-s, dotless-i, dotted-capital-I and
 * fullwidth spellings and control padding still miss through the
 * existing warning/rejection handling (no spelling contains k,
 * the only letter a non-ASCII ROOT fold can produce).
 */
class SkyLayerWeatherBooleanScanContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String MC_PATH = "assets/minecraft/mcpatcher/sky/world0/sky1.properties";
    private static final String BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parseG5(String extra) {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void weatherSpellingsLandInAnyAsciiCase() {
        SkyLayer.ParseResult result = parseG5("weather=CLEAR Rain THUNDER\n");
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(Set.of(SkyLayer.Weather.CLEAR, SkyLayer.Weather.RAIN,
                SkyLayer.Weather.THUNDER), result.layer().weather());
        assertEquals(List.of(), result.warnings());

        SkyLayer.ParseResult absent = parseG5("");
        assertTrue(absent.isValid(), String.valueOf(absent.rejectionReason()));
        assertEquals(Set.of(SkyLayer.Weather.CLEAR), absent.layer().weather());
        assertEquals(List.of(), absent.warnings());
    }

    @Test
    void weatherUnicodeAndUnknownTokensStillMiss() {
        SkyLayer.ParseResult result = parseG5(
                "weather=rain ra\u0131n RA\u0130N \uff43\uff4c\uff45\uff41\uff52 bogus\n");
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(Set.of(SkyLayer.Weather.RAIN), result.layer().weather());
        assertEquals(List.of(
                "unknown weather token 'ra\u0131n' ignored",
                "unknown weather token 'RA\u0130N' ignored",
                "unknown weather token '\uff43\uff4c\uff45\uff41\uff52' ignored",
                "unknown weather token 'bogus' ignored"), result.warnings());

        SkyLayer.ParseResult onlyMiss = parseG5("weather=ra\u0131n\n");
        assertFalse(onlyMiss.isValid(),
                "a present weather key with no valid token rejects the layer");
    }

    @Test
    void booleanSpellingsLandInAnyAsciiCase() {
        for (String spelling : List.of("true", "TRUE", "On", "yeS", "1")) {
            SkyLayer.ParseResult result = parseG5("rotate=" + spelling + "\n");
            assertTrue(result.isValid(), spelling);
            assertTrue(result.layer().rotate(), spelling);
            assertEquals(List.of(), result.warnings(), spelling);
        }
        for (String spelling : List.of("false", "FALSE", "Off", "nO", "0",
                "\\u000bfalse", " false ")) {
            SkyLayer.ParseResult result = parseG5("rotate=" + spelling + "\n");
            assertTrue(result.isValid(), spelling);
            assertFalse(result.layer().rotate(), spelling);
            assertEquals(List.of(), result.warnings(), spelling);
        }
        SkyLayer.ParseResult fade = SkyLayer.parse(
                McPatcherProperties.parse("fade=OFF\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(fade.isValid(), String.valueOf(fade.rejectionReason()));
        assertFalse(fade.layer().fade());
        assertEquals(List.of(), fade.warnings());
    }

    @Test
    void booleanUnicodeControlAndGarbledValuesStillMiss() {
        for (String spelling : List.of("fal\u017fe", "ye\u017f", "maybe")) {
            SkyLayer.ParseResult result = parseG5("rotate=" + spelling + "\n");
            assertTrue(result.isValid(), spelling);
            assertTrue(result.layer().rotate(), spelling);
            assertEquals(List.of("invalid rotate '" + spelling
                    + "'; using default true"), result.warnings(), spelling);
        }
        SkyLayer.ParseResult control = parseG5("rotate=\\u0001false\n");
        assertTrue(control.isValid());
        assertTrue(control.layer().rotate());
        assertEquals(List.of("invalid rotate '\u0001false'; using default true"),
                control.warnings());

        SkyLayer.ParseResult fade = SkyLayer.parse(
                McPatcherProperties.parse("fade=n\u03bf\n"
                        + "startFadeIn=6:00:00\nendFadeIn=7:00:00\nendFadeOut=18:00:00\n"),
                MC_PATH, SkyLayer.Profile.MCPATCHER);
        assertTrue(fade.isValid(), String.valueOf(fade.rejectionReason()));
        assertTrue(fade.layer().fade());
        assertEquals(List.of("invalid fade 'n\u03bf'; using default true"),
                fade.warnings());
    }

    @Test
    void sameLengthNearMissesStillMiss() {
        SkyLayer.ParseResult result = parseG5("weather=cleax raim thundar rain\n");
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        assertEquals(Set.of(SkyLayer.Weather.RAIN), result.layer().weather());
        assertEquals(3, result.warnings().size());
        for (String garbled : new String[] {"2", "ox", "yex", "trux", "falze"}) {
            SkyLayer.ParseResult bool = parseG5("rotate=" + garbled + "\n");
            assertTrue(bool.layer().rotate(), garbled);
            assertEquals(1, bool.warnings().size(), garbled);
        }
    }

}
