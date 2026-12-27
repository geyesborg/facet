package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.gui.MapItemRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.storage.MapData;
import org.soutalab.facet.core.frame.MapAtlasWiring;
import org.soutalab.facet.forge.MapAtlasDrawSeat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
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
 * <p>Draw-side consumption (q-facet-v040-1945): the HEAD hook also hands
 * the published plan to {@link MapAtlasDrawSeat}, which uploads each due
 * tile into the shared atlas texture. The two redirects below are the
 * immediate-recorder application: when vanilla binds a map texture that
 * owns an atlas slot, the atlas texture is bound instead and the slot is
 * remembered; while a slot is remembered, the {@code BufferBuilder.tex}
 * calls of this draw are remapped into the slot's atlas UV rect through
 * {@link MapAtlasWiring#remapUv}. Any other bind inside the draw (map
 * decorations bind their own texture) clears the remembered slot, so only
 * the map quad itself is remapped.
 *
 * <p>Fallback is structural: with no registered map textures the scheduler
 * drains an empty plan and the draw proceeds exactly as vanilla, and a map
 * whose pixels never entered the atlas (unregistered, or the atlas was
 * full and {@code acquire} returned -1) owns no slot, so its bind and UVs
 * pass through untouched — the vanilla per-map path.
 */
@Mixin(MapItemRenderer.class)
public class MapItemRendererMapAtlasMixin {

    @Unique
    private static long facet$drawCounter;

    /** Atlas slot whose UV rect the current draw's tex calls remap into, or -1. */
    @Unique
    private static int facet$activeSlot = -1;

    /** GL id of the texture the active slot belongs to, for {@code remapUv}. */
    @Unique
    private static int facet$activeTextureId = -1;

    @Inject(method = {"renderMap", "func_148250_a"}, at = @At("HEAD"), require = 0)
    private void facet$scheduleMapAtlasUploads(MapData mapData, boolean noOverlayRendering,
                                               CallbackInfo info) {
        facet$activeSlot = -1;
        facet$activeTextureId = -1;
        try {
            MapAtlasWiring.shared().scheduler().onMapRender(++facet$drawCounter);
            MapAtlasDrawSeat.executeCurrentPlan();
        } catch (Throwable ignored) {
            // Same rule as the other texture hooks: scheduling is a
            // bookkeeping hint and must never break a map draw. Without it
            // the map keeps the vanilla per-map texture path.
        }
    }

    @Inject(method = {"renderMap", "func_148250_a"}, at = @At("RETURN"), require = 0)
    private void facet$clearMapAtlasDraw(MapData mapData, boolean noOverlayRendering,
                                         CallbackInfo info) {
        facet$activeSlot = -1;
        facet$activeTextureId = -1;
    }

    /**
     * World unload reset (#6655): {@code clearLoadedMaps} deletes every
     * loaded map's dynamic texture through {@code TextureManager.deleteTexture}
     * (whose hook drops each map's identity and slot) and runs from
     * {@code EntityRenderer.resetData} when the world unloads. At RETURN no
     * loaded map remains, so the shared atlas pixel buffer, scheduler/draw
     * consumer and GL atlas texture are reset; the next map draw recreates
     * the atlas from fresh tiles. Resource reload does not delete map
     * textures and leaves live atlas mappings alone.
     */
    @Inject(method = {"clearLoadedMaps", "func_148249_a"}, at = @At("RETURN"), require = 0)
    private void facet$resetMapAtlasOnClear(CallbackInfo info) {
        try {
            MapAtlasDrawSeat.resetAll();
        } catch (Throwable ignored) {
            // Same rule as the other map atlas hooks: a bookkeeping reset
            // must never break clearing the loaded maps.
        }
    }

    /**
     * The bind half of the draw-side consumption: a bind of a slotted map
     * texture binds the atlas texture instead and arms the UV remap; every
     * other bind (decorations, unslotted maps) runs vanilla and disarms it.
     */
    @Redirect(method = {"renderMap", "func_148250_a"}, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/texture/TextureManager;func_110577_a(Lnet/minecraft/util/ResourceLocation;)V",
                    remap = false))
    private void facet$bindMapAtlasTexture(TextureManager textureManager, ResourceLocation location) {
        try {
            ITextureObject texture = location == null ? null : textureManager.getTexture(location);
            int slot = texture == null ? -1
                    : MapAtlasWiring.shared().slotForTexture(texture.getGlTextureId());
            int atlasTextureId = slot < 0 ? -1 : MapAtlasDrawSeat.atlasTextureId();
            if (slot >= 0 && atlasTextureId >= 0) {
                GlStateManager.bindTexture(atlasTextureId);
                facet$activeSlot = slot;
                facet$activeTextureId = texture.getGlTextureId();
                return;
            }
        } catch (Throwable ignored) {
            // Fall through to the vanilla bind: the map keeps its own texture.
        }
        facet$activeSlot = -1;
        facet$activeTextureId = -1;
        textureManager.bindTexture(location);
    }

    /**
     * The UV half of the draw-side consumption: while a slot is armed, the
     * quad's vanilla 0..1 UVs are remapped into the slot's atlas rect; with
     * no slot armed the call passes through unchanged.
     */
    /** Caller-owned destination for the allocation-free UV remap (#1822):
     * read synchronously into the builder below, never retained. */
    private static final float[] facet$remapScratch = new float[2];

    @Redirect(method = {"renderMap", "func_148250_a"}, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/BufferBuilder;func_181673_a(DD)Lnet/minecraft/client/renderer/BufferBuilder;",
                    remap = false))
    private BufferBuilder facet$remapMapAtlasUv(BufferBuilder builder, double u, double v) {
        if (facet$activeSlot >= 0) {
            try {
                float[] remapped = MapAtlasWiring.shared()
                        .remapUvInto(facet$activeTextureId, (float) u, (float) v, facet$remapScratch);
                return builder.tex(remapped[0], remapped[1]);
            } catch (Throwable ignored) {
                // Fall through to the vanilla UVs.
            }
        }
        return builder.tex(u, v);
    }
}
