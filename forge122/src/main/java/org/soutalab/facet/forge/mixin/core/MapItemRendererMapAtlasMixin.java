package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.MapItemRenderer;
import net.minecraft.world.storage.MapData;
import org.soutalab.facet.core.frame.MapAtlasWiring;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MapItemRenderer connection for the map atlas (issue #429 section 2,
 * q-facet-v040-1505).
 *
 * <p>The identity and pixel seats feed {@link MapAtlasWiring} from texture
 * registration and dynamic-texture announcements, but nothing presented a
 * map afterwards, so dirty atlas tiles were never scheduled for re-upload.
 * This hook is that presentation seat: every vanilla map draw first runs
 * the wiring's upload scheduler, which coalesces all tile updates announced
 * since the previous draw into one plan (see
 * {@code MapAtlasUploadScheduler}) and publishes it as the scheduler's
 * current plan for the renderer seat that owns the atlas texture.
 *
 * <p>The scheduler's frame index is a draw counter here: an extra index
 * only splits a plan across draws, it can never duplicate or drop a tile,
 * because a drained slot's dirty flag is cleared exactly once and a tile
 * re-dirtied afterwards carries a newer version into the next plan.
 *
 * <p>Fallback is structural: with no registered map textures the scheduler
 * drains an empty plan and the draw proceeds exactly as vanilla.
 */
@Mixin(MapItemRenderer.class)
public class MapItemRendererMapAtlasMixin {

    @Unique
    private static long facet$drawCounter;

    @Inject(method = {"renderMap", "func_191205_a"}, at = @At("HEAD"), require = 0)
    private void facet$scheduleMapAtlasUploads(MapData mapData, boolean noOverlayRendering,
                                               CallbackInfo info) {
        try {
            MapAtlasWiring.shared().scheduler().onMapRender(++facet$drawCounter);
        } catch (Throwable ignored) {
            // Same rule as the other texture hooks: scheduling is a
            // bookkeeping hint and must never break a map draw. Without it
            // the map keeps the vanilla per-map texture path.
        }
    }
}
