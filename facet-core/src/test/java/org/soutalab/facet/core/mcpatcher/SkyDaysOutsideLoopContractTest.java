package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The G5 day index is in [0, daysLoop), so a {@code days=} list no
 * range of which intersects that interval - {@code days=8-9} at the
 * default loop of 8, {@code days=-1} - could never match and the
 * layer silently never drew, with no warning. That is the
 * present-but-no-valid form {@code heights=}/{@code weather=}
 * already reject whole; a range partly overlapping the loop still
 * narrows the layer.
 */
class SkyDaysOutsideLoopContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parse(String extra) {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void daysOutsideTheLoopRejectTheLayer() {
        assertFalse(parse("days=8-9\n").isValid(),
                "days 8-9 never occur in the default 8-day loop");
        assertFalse(parse("days=-1\n").isValid(),
                "a negative day never occurs");
        assertFalse(parse("days=16\ndaysLoop=16\n").isValid(),
                "day 16 is outside a 16-day loop indexed 0..15");
        assertTrue(parse("days=8-9\n").rejectionReason().contains("daysLoop"),
                parse("days=8-9\n").rejectionReason());
    }

    @Test
    void daysInsideOrPartlyOverlappingTheLoopStillParse() {
        assertTrue(parse("days=7\n").isValid());
        assertTrue(parse("days=0-7\n").isValid());
        assertTrue(parse("days=8\ndaysLoop=16\n").isValid(),
                "the same day is genuine in a longer loop");
        assertTrue(parse("days=6-9\n").isValid(),
                "a range partly overlapping the loop still narrows the layer");
        assertTrue(parse("").isValid(), "no days= key stays unconstrained");
    }
}
