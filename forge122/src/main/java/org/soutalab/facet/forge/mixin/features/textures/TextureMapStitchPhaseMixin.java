package org.soutalab.facet.forge.mixin.features.textures;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.soutalab.facet.impl.model.ModelPhaseTrace;

import java.util.Map;

/**
 * Item 338a instrument: the stitch bracket on {@code TextureMap.loadTextureAtlas} (the real
 * stitch, not {@code loadSprites}). Kept in its own file so the instrument can be removed
 * without touching the existing TextureMap mixins. The trace records whether the stitch ran
 * inside the ModelManager bracket, which settles the listener-order question empirically.
 * The whole atlas load is wrapped so the batch and trace bracket close in a finally when the
 * load throws instead of staying open until the next begin (issue #6656).
 */
@Mixin(TextureMap.class)
public class TextureMapStitchPhaseMixin {
    @Shadow
    @Final
    private Map<String, TextureAtlasSprite> mapUploadedSprites;

    @WrapMethod(method = "loadTextureAtlas", require = 0)
    private void facet$stitchBracket(IResourceManager resourceManager, Operation<Void> original) {
        facet$runStitchBracket((TextureMap) (Object) this, this.mapUploadedSprites,
                resourceManager, original);
    }

    @Unique
    private static void facet$runStitchBracket(TextureMap atlas,
            Map<String, TextureAtlasSprite> uploadedSprites,
            IResourceManager resourceManager, Operation<Void> original) {
        ModelPhaseTrace.stitchBegin();
        // Bracket the entire atlas stitch upload loop in a single Vulkan patch batch:
        // TextureMap.finishLoading uploads tens of thousands of sprites one by one through
        // TextureUtil.uploadTextureMipmap, and submitting each sprite individually creates
        // O(sprites) command buffers, barriers and fence waits (measured: 48,835 submits in
        // a 250-mod pack). Pending batching attaches automatically as soon as sprite #1 creates
        // the atlas mirror and flushes in a handful of batched multi-region transfers.
        try {
            facet$openStitchBatch(atlas.getGlTextureId());
        } catch (Throwable ignored) {
            // A batching hint must never break atlas stitching.
        }
        try {
            original.call(resourceManager);
        } finally {
            facet$closeStitchBatch(uploadedSprites);
        }
    }

    @Unique
    private static void facet$openStitchBatch(int glTextureId) {
        org.soutalab.facet.vulkan.FacetBackend backend =
                org.soutalab.facet.vulkan.FacetBackends.current();
        if (backend != null) {
            backend.beginAnimationUploads(glTextureId);
        }
    }

    @Unique
    private static void facet$closeStitchBatch(Map<String, TextureAtlasSprite> uploadedSprites) {
        try {
            org.soutalab.facet.vulkan.FacetBackend backend =
                    org.soutalab.facet.vulkan.FacetBackends.current();
            if (backend != null) {
                backend.endAnimationUploads();
            }
        } catch (Throwable ignored) {
            // A batching hint must never break atlas stitching.
        }
        if (!ModelPhaseTrace.ENABLED) {
            return;
        }
        ModelPhaseTrace.stitchEnd(uploadedSprites == null ? -1 : uploadedSprites.size());
    }
}
