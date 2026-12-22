package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code String.trim} strips every control at or below space, so a
 * Custom Sky blend, weather token, rotate boolean or speed padded
 * with one - a properties unicode escape decodes to it - landed as
 * the genuine value. Properties whitespace is ASCII: only
 * space/tab/CR/LF/VT/FF strip now, and control padding warns or
 * rejects like garbage.
 */
class SkyLayerControlPaddingContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parse(String extra) {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void controlPaddedValuesDoNotLand() {
        SkyLayer.ParseResult weather = parse("weather=\\u0001rain\n");
        assertFalse(weather.isValid(),
                "SOH-padded weather token is no valid token, so the layer rejects");

        SkyLayer.ParseResult blend = parse("blend=\\u0002alpha\n");
        assertTrue(blend.isValid());
        assertEquals(SkyLayer.BlendMode.ADD, blend.layer().blend().mode(),
                "STX-padded blend falls back to add with a warning, not alpha");
        assertFalse(blend.warnings().isEmpty());

        SkyLayer.ParseResult rotate = parse("rotate=\\u0001false\n");
        assertTrue(rotate.isValid());
        assertTrue(rotate.layer().rotate(),
                "SOH-padded rotate keeps the default true with a warning");
        assertFalse(rotate.warnings().isEmpty());

        SkyLayer.ParseResult speed = parse("speed=\\u00012.0\n");
        assertTrue(speed.isValid());
        assertEquals(1.0f, speed.layer().speed(), 0.0f,
                "SOH-padded speed keeps the default with a warning");
        assertFalse(speed.warnings().isEmpty());
    }

    @Test
    void canonicalValuesUnchanged() {
        SkyLayer.ParseResult plain = parse(
                "weather=rain \nblend=alpha\nrotate=false\nspeed=2.0\n");
        assertTrue(plain.isValid(), String.valueOf(plain.rejectionReason()));
        assertEquals(java.util.Set.of(SkyLayer.Weather.RAIN), plain.layer().weather());
        assertEquals(SkyLayer.BlendMode.ALPHA, plain.layer().blend().mode());
        assertFalse(plain.layer().rotate());
        assertEquals(2.0f, plain.layer().speed(), 0.0f);

        SkyLayer.ParseResult vt = parse("blend=\\u000balpha\n");
        assertTrue(vt.isValid());
        assertEquals(SkyLayer.BlendMode.ALPHA, vt.layer().blend().mode(),
                "VT is ASCII whitespace and still strips");
    }
}
