package org.soutalab.celtium.forge.mixin.compat;

import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
import org.soutalab.celtium.impl.compat.littletiles.LittleTilesTokens;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.reflect.Method;

/**
 * Form A's trigger repair for LittleTiles (COMPAT-LT-FORMA-IMPL-2026-11-30): LT builds a
 * tile entity's render-buffer cache only when {@code RenderingThread.addCoordToUpdate} can
 * name a render chunk for its position, and Facet's full replacement keeps no chunks in
 * the view frustum, so the lookup always came back null and LT's world geometry never
 * presented. This redirect keeps the real lookup first (a configuration where vanilla
 * chunks exist is untouched) and falls back to the adapter's bare {@link RenderChunk}
 * token for the position - enough for LT's own machinery to build the cache the terrain
 * driver then consumes directly.
 *
 * <p>The target is named as a string and nothing in this class references an LT type, so
 * the mixin costs nothing when LittleTiles is absent: the target class simply never
 * loads. The redirect is {@code require = 0}: an LT build whose {@code addCoordToUpdate}
 * no longer carries this exact call degrades to the unpatched behaviour (no tokens, LT
 * structures do not present) instead of failing LT's own class. The real lookup is
 * replicated reflectively because {@code
 * ViewFrustum.getRenderChunk} is protected (the reason LT itself calls it through
 * reflection); both the MCP and SRG names are tried, and any failure reads as "no real
 * chunk", exactly LT's own semantics.
 */
@Mixin(targets = "com.creativemd.littletiles.client.render.cache.RenderingThread", remap = false)
public class LittleTilesRenderingThreadMixin {

    private static volatile Method celtium$getRenderChunk;

    @Redirect(method = "addCoordToUpdate", remap = false, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/creativemd/littletiles/client/render/world/RenderUtils;"
                            + "getRenderChunk(Lnet/minecraft/client/renderer/ViewFrustum;"
                            + "Lnet/minecraft/util/math/BlockPos;)"
                            + "Lnet/minecraft/client/renderer/chunk/RenderChunk;"))
    private static RenderChunk celtium$tokenChunk(ViewFrustum frustum, BlockPos pos) {
        RenderChunk real = celtium$realChunk(frustum, pos);
        return real != null ? real : LittleTilesTokens.tokenFor(pos);
    }

    private static RenderChunk celtium$realChunk(ViewFrustum frustum, BlockPos pos) {
        if (frustum == null) {
            return null;
        }
        try {
            Method method = celtium$getRenderChunk;
            if (method == null) {
                try {
                    method = ViewFrustum.class.getDeclaredMethod("getRenderChunk", BlockPos.class);
                } catch (NoSuchMethodException e) {
                    method = ViewFrustum.class.getDeclaredMethod("func_178161_a", BlockPos.class);
                }
                method.setAccessible(true);
                celtium$getRenderChunk = method;
            }
            return (RenderChunk) method.invoke(frustum, pos);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
