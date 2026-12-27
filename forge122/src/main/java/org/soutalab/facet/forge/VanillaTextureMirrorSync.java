package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;
import org.soutalab.facet.glcompat.hooks.GLSMHooks;

/**
 * The host half of the GLSM texture-bind mirror (census q-facet-v040-0943, seats (a)/(f)).
 * <p>
 * GLSM reports every executed {@code GL_TEXTURE_2D} bind - cache hits included - through
 * {@link GLSMHooks#notifyTextureBindSync}, but the callback was never registered, so the
 * report went nowhere: a texture bound through the raw-GL route (GL11 calls converted by
 * GLSM) never reached vanilla's {@code GlStateManager} mirror, and a mod that reads that
 * mirror reflectively to restore a prior binding (the Mobends shape, and third-party state
 * trackers of the CodeChickenLib shape) picked up the stale name - initially 0, which
 * unbinds unit 0 and leaves display-list replays untextured.
 * <p>
 * Vanilla's own {@code GlStateManager.bindTexture} route does not pass through here: the mixin
 * there cancels the body and writes the name through {@link VanillaStateRecord}. This registration
 * covers only the converted route, and writes exactly what vanilla's body would have
 * written for the same bind: the bound name, into the active unit's slot.
 */
public final class VanillaTextureMirrorSync {

    private static boolean installed;

    private VanillaTextureMirrorSync() {
    }

    /**
     * Registers the bind-sync callback with GLSM. Idempotent, and called once from mod
     * construction - before any converted bind can be observed by a mirror reader.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        GLSMHooks.textureBindSyncCallback = VanillaTextureMirrorSync::onTextureBound;
    }

    /**
     * Mirrors one executed bind into vanilla's texture state. Units outside vanilla's own
     * table have no mirror slot - vanilla could not represent them either - and are
     * dropped. The write is a plain field store on the render thread, the same write
     * vanilla's own bind performs; a failure here must never break the bind that caused
     * it, so it is guarded like every other mirror write in this codebase.
     */
    static void onTextureBound(int textureUnit, int textureId) {
        try {
            final GlStateManager.TextureState[] textureState = GlStateManager.textureState;
            if (textureUnit < 0 || textureUnit >= textureState.length) {
                return;
            }
            final GlStateManager.TextureState state = textureState[textureUnit];
            if (state != null) {
                state.textureName = textureId;
            }
        } catch (Throwable ignored) {
            // The mirror is a compatibility surface for reflective readers, never a
            // rendering dependency: its failure is reported by its absence only.
        }
    }
}
