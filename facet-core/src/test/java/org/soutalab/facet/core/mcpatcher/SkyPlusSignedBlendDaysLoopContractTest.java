package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero numeric blend factor / {@code daysLoop}
 * used to land as the plain form through {@code Integer.parseInt}, so
 * {@code blend=+770 771} was a genuine custom blend (alpha in G5),
 * {@code blend=-0 769} genuine burn factors, and {@code daysLoop=+8}
 * a genuine loop, even though the grammar writes plain digits and
 * negative/garbled values already fall through invalid/rejected.
 * Both fields must now be plain digits; canonical forms are unchanged.
 */
class SkyPlusSignedBlendDaysLoopContractTest {

    private static SkyLayer.Blend blend(String raw, SkyLayer.Profile profile) {
        return SkyLayer.Blend.parse(raw, profile, new ArrayList<>());
    }

    private static SkyLayer.ParseResult g5Layer(String daysLoop) {
        String text = "source=sky1.png\n"
                + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                + "daysLoop=" + daysLoop + "\n";
        return SkyLayer.parse(McPatcherProperties.parse(text),
                "assets/minecraft/optifine/sky/world0/sky1.properties",
                SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void mcpatcherPlusSignedAndSignedZeroBlendFactorsAreInvalid() {
        assertNull(blend("+770 771", SkyLayer.Profile.MCPATCHER));
        assertNull(blend("770 +771", SkyLayer.Profile.MCPATCHER));
        assertNull(blend("-0 769", SkyLayer.Profile.MCPATCHER));
        assertNull(blend("1 -0", SkyLayer.Profile.MCPATCHER));
    }

    @Test
    void g5PlusSignedAndSignedZeroBlendFactorsFallBackToAdd() {
        assertEquals(SkyLayer.BlendMode.ADD,
                blend("+770 771", SkyLayer.Profile.OPTIFINE_G5).mode());
        assertEquals(SkyLayer.BlendMode.ADD,
                blend("-0 769", SkyLayer.Profile.OPTIFINE_G5).mode());
        assertEquals(SkyLayer.BlendMode.ADD,
                blend("1 -0", SkyLayer.Profile.OPTIFINE_G5).mode());
    }

    @Test
    void plusSignedDaysLoopIsRejected() {
        assertFalse(g5Layer("+8").isValid());
        assertFalse(g5Layer("-0").isValid());
    }

    @Test
    void validAndMalformedNeighbourFormsAreUnchanged() {
        SkyLayer.Blend custom = blend("770 771", SkyLayer.Profile.MCPATCHER);
        assertEquals(SkyLayer.BlendMode.CUSTOM, custom.mode());
        assertEquals(770, custom.srcFactor());
        assertEquals(771, custom.dstFactor());
        assertEquals(SkyLayer.BlendMode.CUSTOM,
                blend("0770 0771", SkyLayer.Profile.MCPATCHER).mode());
        assertEquals(SkyLayer.BlendMode.ALPHA,
                blend("770 771", SkyLayer.Profile.OPTIFINE_G5).mode());
        assertEquals(SkyLayer.BlendMode.BURN,
                blend("0 769", SkyLayer.Profile.OPTIFINE_G5).mode());
        assertEquals(SkyLayer.BlendMode.ALPHA,
                blend("alpha", SkyLayer.Profile.MCPATCHER).mode());
        assertNull(blend("-1 771", SkyLayer.Profile.MCPATCHER));
        assertNull(blend("999 771", SkyLayer.Profile.MCPATCHER));

        assertTrue(g5Layer("8").isValid());
        assertEquals(8, g5Layer("8").layer().daysLoop());
        assertEquals(8, g5Layer("08").layer().daysLoop());
        assertFalse(g5Layer("0").isValid());
        assertFalse(g5Layer("-1").isValid());
        assertFalse(g5Layer("eight").isValid());
    }
}
