package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The {@code EntityViewRenderEvent} probe matrix (#6273), pinned at the
 * source seam the offline suite can check.
 * <p>
 * The probe lives in the validation client, which the offline suite does not
 * compile against Forge, so its handler signatures and mode spellings are
 * pinned here as literals: a rename or a dropped member fails in CI instead
 * of silently shrinking the matrix a live leg thinks it ran. The probe's
 * behaviour in a running game is covered by the fixture legs that opt into
 * it ({@code cameraEventProbe} plus one {@code cameraEventMode} per leg);
 * this test proves the matrix exists and defaults to the pre-existing
 * direct-GL shape, not that any effect survives Facet's renderer.
 */
class CameraEventProbeMatrixPinTest {

    private static final String PROBE =
            "validation/client/src/main/java/org/soutalab/facet/validation/CameraEventProbe.java";

    private static String probe() throws Exception {
        Path direct = Paths.get(PROBE);
        Path fromModule = Paths.get("../" + PROBE);
        return Files.readString(Files.exists(direct) ? direct : fromModule);
    }

    @Test
    void everyFamilyMemberHasAHandlerAndACensusName() throws Exception {
        String probe = probe();
        String[][] members = {
            {"EntityViewRenderEvent.CameraSetup", "CameraSetup"},
            {"EntityViewRenderEvent.FOVModifier", "FOVModifier"},
            {"EntityViewRenderEvent.FogColors", "FogColors"},
            {"EntityViewRenderEvent.FogDensity", "FogDensity"},
            {"EntityViewRenderEvent.RenderFogEvent", "RenderFogEvent"},
            {"FOVUpdateEvent", "FOVUpdateEvent"},
        };
        for (String[] member : members) {
            assertTrue(probe.contains("(" + member[0] + " event)"),
                    "a handler takes " + member[0]);
            assertTrue(probe.contains("census(\"" + member[1] + "\""),
                    member[1] + " logs a first-fire census line under its own name");
        }
        assertTrue(probe.contains("FACET_ENTITY_VIEW_EVENT member="),
                "census lines share the greppable prefix");
        assertTrue(probe.contains("\" seq=\" + (++this.censusSeq)"),
                "census lines carry firing order, not just presence");
    }

    @Test
    void eachEffectModeUsesTheForgeSetterShape() throws Exception {
        String probe = probe();
        assertTrue(probe.contains("event.setYaw(event.getYaw() + this.yaw)"),
                "setters mode offsets yaw from the arriving value");
        assertTrue(probe.contains("event.setPitch(event.getPitch() + this.pitch)"),
                "setters mode offsets pitch from the arriving value");
        assertTrue(probe.contains("event.setRoll(event.getRoll() + this.roll)"),
                "setters mode offsets roll from the arriving value");
        assertTrue(probe.contains("event.setFOV(this.fov)"),
                "fovModifier mode sets the raw FOV");
        assertTrue(probe.contains("event.setRed(this.fogRed)")
                        && probe.contains("event.setGreen(this.fogGreen)")
                        && probe.contains("event.setBlue(this.fogBlue)"),
                "fogColors mode sets all three channels");
        assertTrue(probe.contains("event.setDensity(this.fogDensity)")
                        && probe.contains("event.setCanceled(true)"),
                "fogDensity mode sets the density and cancels, as Forge requires");
        assertTrue(probe.contains("event.setNewfov(this.fovMultiplier)"),
                "fovUpdate mode uses Forge 1.12.2's setNewfov spelling");
        assertFalse(probe.contains("setNewFov"),
                "the modern setNewFov spelling does not exist on 1.12.2");
    }

    @Test
    void theDefaultModeIsThePreExistingDirectGlShape() throws Exception {
        String probe = probe();
        assertTrue(probe.contains("HarnessConfig.string(\"cameraEventMode\", \"glRotate\")"),
                "no mode configured means the original GVCLib-shaped leg");
        assertTrue(probe.contains("GL11.glRotatef(this.yaw, 0.0F, 1.0F, 0.0F)"),
                "the direct GL rotate is unchanged");
        assertTrue(probe.contains("HarnessConfig.integer(\"cameraEventStartTick\", 300)"),
                "the effect start tick keeps its original default");
        assertTrue(probe.contains("finiteFloat(\"cameraEventYaw\", 75.0F)"),
                "the yaw offset keeps its original default");
    }

    @Test
    void unknownModesAndBadValuesAreNamedNotSilent() throws Exception {
        String probe = probe();
        assertTrue(probe.contains("unknown cameraEventMode="),
                "an unknown mode is named in the log");
        assertTrue(probe.contains("using observe"),
                "an unknown mode falls back to census-only, not to an effect");
        assertTrue(probe.contains("Float.isFinite(value)"),
                "non-finite probe values are refused");
        assertTrue(probe.contains("bad value "),
                "a refused probe value is named with its key");
    }
}
