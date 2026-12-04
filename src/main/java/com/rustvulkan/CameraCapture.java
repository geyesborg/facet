package com.rustvulkan;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;

public final class CameraCapture {
    public record Pose(double x, double y, double z, float fov, CameraTransform.Snapshot transform) {
    }

    private static WorldFeed owner;
    private static Thread capturingThread;
    private static float fov;
    private static Pose current;

    private CameraCapture() {
    }

    static void attach(WorldFeed feed) {
        owner = feed;
    }

    static void resetFrame() {
        capturingThread = null;
        current = null;
    }

    static Pose current() {
        return current;
    }

    public static void begin() {
        capturingThread = owner != null && NativeRender.ready() ? Thread.currentThread() : null;
        fov = 70;
        // A stack underflow between frames is forgotten the same way the old
        // per-frame tracker reset its validity flag.
        com.rustvulkan.gl.GlState.clearStackUnderflow();
    }

    public static void fov(float value) {
        if (capturing()) {
            fov = value;
        }
    }

    public static void finish(float partialTicks) {
        if (!capturing()) {
            return;
        }
        capturingThread = null;
        Entity entity = Minecraft.getMinecraft().getRenderViewEntity();
        // The mirror already tracks every matrix op (raw GL included), so the
        // camera transform is read off it rather than mirrored a second time.
        // An underflowed stack clamps instead of invalidating — the flag keeps
        // the old "no faithful matrix this frame" rejection.
        CameraTransform.Snapshot transform = com.rustvulkan.gl.GlState.stackUnderflow()
                ? null : CameraTransform.snapshot(com.rustvulkan.gl.GlState.modelview());
        if (entity == null || transform == null || !Float.isFinite(fov) || fov <= 0 || fov >= 180) {
            current = null;
            return;
        }
        current = new Pose(
                entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks + transform.offset()[0],
                entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks + transform.offset()[1],
                entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks + transform.offset()[2],
                fov, transform);
        owner.publishCamera(partialTicks, current);
    }

    private static boolean capturing() { return capturingThread == Thread.currentThread(); }
}
