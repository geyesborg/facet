package org.soutalab.facet.validation;

import org.soutalab.facet.harness.HarnessConfig;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.FOVUpdateEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;

/**
 * Opt-in probe matrix for the Forge {@code EntityViewRenderEvent} family plus
 * {@code FOVUpdateEvent} (#6273). Registered only when the harness sets
 * {@code cameraEventProbe=true}; no production behaviour changes.
 * <p>
 * Every member logs one first-fire census line
 * ({@code FACET_ENTITY_VIEW_EVENT member=... seq=...}) so a leg can tell which
 * members fire, and in what order, before judging whether an effect survived.
 * Exactly one effect mode runs, chosen by {@code cameraEventMode}:
 * <ul>
 *   <li>{@code glRotate} (default, unchanged): direct {@code GL11.glRotatef}
 *       yaw inside {@code CameraSetup}, the GVCLib shape.</li>
 *   <li>{@code setters}: {@code CameraSetup.setYaw/setPitch/setRoll}, each
 *       adding the configured offset to the value the event arrived with.</li>
 *   <li>{@code fovModifier}: {@code FOVModifier.setFOV(cameraEventFov)}.</li>
 *   <li>{@code fogColors}: {@code FogColors} set to the configured RGB.</li>
 *   <li>{@code fogDensity}: {@code FogDensity.setDensity(...)} and cancel,
 *       which Forge requires for the density to take effect.</li>
 *   <li>{@code fovUpdate}: {@code FOVUpdateEvent.setNewfov(...)} with the
 *       configured absolute FOV multiplier.</li>
 *   <li>{@code observe}: census only, no effect.</li>
 * </ul>
 * An unknown mode is named in a warning and treated as {@code observe}, never
 * silently as the default effect. Effects start at
 * {@code cameraEventStartTick}; the census records first fire from join so a
 * member that only fires early is still counted. {@code RenderFogEvent} has
 * no setters in Forge 1.12.2, so it is census-only in every mode.
 */
final class CameraEventProbe {
    private final int startTick = HarnessConfig.integer("cameraEventStartTick", 300);
    private final float yaw = finiteFloat("cameraEventYaw", 75.0F);
    private final float pitch = finiteFloat("cameraEventPitch", 0.0F);
    private final float roll = finiteFloat("cameraEventRoll", 15.0F);
    private final float fov = finiteFloat("cameraEventFov", 50.0F);
    private final float fogRed = finiteFloat("cameraEventFogRed", 1.0F);
    private final float fogGreen = finiteFloat("cameraEventFogGreen", 0.0F);
    private final float fogBlue = finiteFloat("cameraEventFogBlue", 1.0F);
    private final float fogDensity = finiteFloat("cameraEventFogDensity", 0.05F);
    private final float fovMultiplier = finiteFloat("cameraEventFovMultiplier", 0.5F);
    private final String mode = resolveMode(HarnessConfig.string("cameraEventMode", "glRotate"));

    private int censusSeq;
    private boolean announced;
    private boolean sawCameraSetup;
    private boolean sawFovModifier;
    private boolean sawFogColors;
    private boolean sawFogDensity;
    private boolean sawRenderFog;
    private boolean sawFovUpdate;

    private static float finiteFloat(String key, float defaultValue) {
        String raw = HarnessConfig.string(key, Float.toString(defaultValue));
        try {
            float value = Float.parseFloat(raw);
            if (Float.isFinite(value)) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Named below; a bad probe value must not kill the leg at startup.
        }
        System.out.println("[Facet] FACET_CAMERA_EVENT_PROBE bad value " + key + "=" + raw
                + " using " + defaultValue);
        return defaultValue;
    }

    private static String resolveMode(String requested) {
        switch (requested) {
            case "glRotate":
            case "setters":
            case "fovModifier":
            case "fogColors":
            case "fogDensity":
            case "fovUpdate":
            case "observe":
                return requested;
            default:
                System.out.println("[Facet] FACET_CAMERA_EVENT_PROBE unknown cameraEventMode="
                        + requested + " using observe");
                return "observe";
        }
    }

    private int tickOrMinusOne() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.player == null ? -1 : mc.player.ticksExisted;
    }

    private boolean effectDue() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.player != null && mc.world != null && mc.player.ticksExisted >= this.startTick;
    }

    private void census(String member, String values) {
        System.out.println("[Facet] FACET_ENTITY_VIEW_EVENT member=" + member
                + " seq=" + (++this.censusSeq) + " tick=" + tickOrMinusOne() + " " + values);
    }

    private void announce() {
        if (!this.announced) {
            this.announced = true;
            System.out.println("[Facet] FACET_CAMERA_EVENT_PROBE tick=" + tickOrMinusOne()
                    + " yaw=" + this.yaw + " mode=" + this.mode);
        }
    }

    @SubscribeEvent
    public void camera(EntityViewRenderEvent.CameraSetup event) {
        if (!this.sawCameraSetup) {
            this.sawCameraSetup = true;
            census("CameraSetup", "yaw=" + event.getYaw() + " pitch=" + event.getPitch()
                    + " roll=" + event.getRoll());
        }
        if (!effectDue()) {
            return;
        }
        if ("glRotate".equals(this.mode)) {
            // GVCLib applies its vehicle camera transform through this same direct GL call during CameraSetup.
            GL11.glRotatef(this.yaw, 0.0F, 1.0F, 0.0F);
            announce();
        } else if ("setters".equals(this.mode)) {
            event.setYaw(event.getYaw() + this.yaw);
            event.setPitch(event.getPitch() + this.pitch);
            event.setRoll(event.getRoll() + this.roll);
            announce();
        }
    }

    @SubscribeEvent
    public void fovModifier(EntityViewRenderEvent.FOVModifier event) {
        if (!this.sawFovModifier) {
            this.sawFovModifier = true;
            census("FOVModifier", "fov=" + event.getFOV());
        }
        if (effectDue() && "fovModifier".equals(this.mode)) {
            event.setFOV(this.fov);
            announce();
        }
    }

    @SubscribeEvent
    public void fogColors(EntityViewRenderEvent.FogColors event) {
        if (!this.sawFogColors) {
            this.sawFogColors = true;
            census("FogColors", "red=" + event.getRed() + " green=" + event.getGreen()
                    + " blue=" + event.getBlue());
        }
        if (effectDue() && "fogColors".equals(this.mode)) {
            event.setRed(this.fogRed);
            event.setGreen(this.fogGreen);
            event.setBlue(this.fogBlue);
            announce();
        }
    }

    @SubscribeEvent
    public void fogDensity(EntityViewRenderEvent.FogDensity event) {
        if (!this.sawFogDensity) {
            this.sawFogDensity = true;
            census("FogDensity", "density=" + event.getDensity());
        }
        if (effectDue() && "fogDensity".equals(this.mode)) {
            event.setDensity(this.fogDensity);
            // Forge 1.12.2: the density only takes effect when the event is cancelled.
            event.setCanceled(true);
            announce();
        }
    }

    @SubscribeEvent
    public void renderFog(EntityViewRenderEvent.RenderFogEvent event) {
        if (!this.sawRenderFog) {
            this.sawRenderFog = true;
            census("RenderFogEvent", "fogMode=" + event.getFogMode()
                    + " farPlaneDistance=" + event.getFarPlaneDistance());
        }
        // No setters exist on this event; census only in every mode.
    }

    @SubscribeEvent
    public void fovUpdate(FOVUpdateEvent event) {
        if (!this.sawFovUpdate) {
            this.sawFovUpdate = true;
            census("FOVUpdateEvent", "fov=" + event.getFov()
                    + " newfov=" + event.getNewfov());
        }
        if (effectDue() && "fovUpdate".equals(this.mode)) {
            event.setNewfov(this.fovMultiplier);
            announce();
        }
    }
}
