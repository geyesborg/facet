package com.rustvulkan;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityHanging;
import net.minecraft.entity.EntityLiving;

/** Vanilla {@code RenderLiving.renderLeash} is pure endpoint resolution plus a
 * fixed 25-segment catenary tessellation. Java keeps the resolution (the
 * holder's facing, the leashed entity's neck offset and its brightness) and
 * Rust tessellates both ribbons — the per-frame BufferBuilder round-trip and
 * pass-mesh snapshot disappear entirely. */
public final class NativeLeash {
    private static final double RAD = 0.01745329238474369;

    private NativeLeash() {
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** {@code renderLeash} HEAD: emit the attach-point record and cancel the
     * vanilla draw when the entity pass is capturing. The holder-side
     * interpolation and {@code EntityHanging} flattening are vanilla's math
     * verbatim. */
    public static boolean emit(EntityLiving entity, float partialTicks) {
        Entity holder = entity.getLeashHolder();
        if (!EntityCapture.recording() || holder == null) {
            return false;
        }
        double yaw = lerp(holder.prevRotationYaw, holder.rotationYaw, partialTicks * 0.5F) * RAD;
        double pitch = lerp(holder.prevRotationPitch, holder.rotationPitch, partialTicks * 0.5F) * RAD;
        double cy = Math.cos(yaw), sy = Math.sin(yaw), sp = Math.sin(pitch);
        if (holder instanceof EntityHanging) {
            cy = 0;
            sy = 0;
            sp = -1;
        }
        double cp = Math.cos(pitch);
        double hx = lerp(holder.prevPosX, holder.posX, partialTicks) - cy * 0.7 - sy * 0.5 * cp;
        double hy = lerp(holder.prevPosY + holder.getEyeHeight() * 0.7,
                holder.posY + holder.getEyeHeight() * 0.7, partialTicks) - sp * 0.5 - 0.25;
        double hz = lerp(holder.prevPosZ, holder.posZ, partialTicks) - sy * 0.7 + cy * 0.5 * cp;
        double neck = lerp(entity.prevRenderYawOffset, entity.renderYawOffset, partialTicks) * RAD + Math.PI / 2;
        double ox = Math.cos(neck) * entity.width * 0.4;
        double oz = Math.sin(neck) * entity.width * 0.4;
        double nx = lerp(entity.prevPosX, entity.posX, partialTicks) + ox;
        double ny = lerp(entity.prevPosY, entity.posY, partialTicks) - (1.6 - entity.height) * 0.5;
        double nz = lerp(entity.prevPosZ, entity.posZ, partialTicks) + oz;
        // renderLeash disables texture, lighting and cull; keep depth and fog.
        int flags = GlState.state()[0] & (2 | 4 | 8192);
        EntityCapture.nativeLeash(entity.getEntityId(), hx, hy, hz, nx, ny, nz,
                entity.getBrightnessForRender(), flags);
        JavaLeashes.capture(hx, hy, hz, nx, ny, nz, entity.getBrightnessForRender());
        return true;
    }
}
