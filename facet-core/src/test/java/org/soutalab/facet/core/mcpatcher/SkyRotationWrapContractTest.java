package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkyRotationWrapContractTest {

    private static SkyLayer layer(String text, String path, SkyLayer.Profile profile) {
        SkyLayer.ParseResult result = SkyLayer.parse(McPatcherProperties.parse(text), path, profile);
        assertTrue(result.isValid(), "rejected: " + result.rejectionReason());
        return result.layer();
    }

    @Test
    void hugeFiniteSpeedWrapsIntoOneTurn() {
        SkyFrameInputs inputs = new SkyFrameInputs(0, 6000, 6000.0, 0.25f, 0f, 0f, null, 64);
        SkyLayer g5 = layer("source=sky.png\nspeed=1e30\nstartFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n",
                "assets/minecraft/optifine/sky/world0/sky1.properties", SkyLayer.Profile.OPTIFINE_G5);
        float g5Rotation = SkyEvaluator.rotationDegrees(g5, inputs);
        assertTrue(g5Rotation >= 0.0f && g5Rotation < 360.0f, "g5 rotation " + g5Rotation);
        SkyLayer mc = layer("source=sky.png\nspeed=1e30\nfade=false\n",
                "assets/minecraft/mcpatcher/sky/world0/sky1.properties", SkyLayer.Profile.MCPATCHER);
        float mcRotation = SkyEvaluator.rotationDegrees(mc, inputs);
        assertTrue(mcRotation >= 0.0f && mcRotation < 360.0f, "mc rotation " + mcRotation);
    }

    @Test
    void ordinaryAndNegativeRotationsKeepTheirAngle() {
        SkyFrameInputs inputs = new SkyFrameInputs(0, 6000, 6000.0, 0.25f, 0f, 0f, null, 64);
        SkyLayer mc = layer("source=sky.png\nspeed=1.5\nfade=false\n",
                "assets/minecraft/mcpatcher/sky/world0/sky1.properties", SkyLayer.Profile.MCPATCHER);
        assertEquals(135.0f, SkyEvaluator.rotationDegrees(mc, inputs), 1e-4f);
        SkyLayer reverse = layer("source=sky.png\nspeed=-1.0\nfade=false\n",
                "assets/minecraft/mcpatcher/sky/world0/sky1.properties", SkyLayer.Profile.MCPATCHER);
        assertEquals(270.0f, SkyEvaluator.rotationDegrees(reverse, inputs), 1e-4f);
    }
}
