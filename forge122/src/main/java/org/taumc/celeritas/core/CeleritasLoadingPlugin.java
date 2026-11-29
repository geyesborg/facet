package org.taumc.celeritas.core;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.jetbrains.annotations.Nullable;
import org.soutalab.celtium.core.CeltiumMixinErrorHandler;
import zone.rong.mixinbooter.IEarlyMixinLoader;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@IFMLLoadingPlugin.Name("Celeritas")
@IFMLLoadingPlugin.MCVersion("1.12.2")
public class CeleritasLoadingPlugin implements IFMLLoadingPlugin, IEarlyMixinLoader {
    /**
     * The GL-less window hint is set from a transformer rather than only from a mixin, because a mixin can lose a
     * race it cannot see: measured 2026-10-15, RandomPatches' tweak defines {@code org.lwjgl.opengl.Display} at
     * 8.975 s in the 268-mod E2E pack while Mixin prepares its configurations at 9.837 s (leg
     * {@code gv-e2e-268-xlog}), so {@code core.LwjglxDisplayMixin} never applied and the window got a real GL
     * context. This array is read when the coremod loads, before either.
     */
    /**
     * The earliest Java point this mod controls, and therefore the right place to install the GL-less capabilities.
     * <p>
     * LWJGL's ICD is write-once, so whoever sets capabilities first supplies the addresses every generated GL class
     * reads; the plugin's {@code onLoad} (7.1 s) is already too late in a 268-mod pack. Measured offline: a set built
     * from this stub's own 427 extension names has {@code GL_ARB_shader_objects=true} and a real
     * {@code glCreateShaderObjectARB} address, while one built from the stub's empty {@code GL_EXTENSIONS} answer has
     * {@code false} and {@code 0x0} - which is the abort the pack legs keep hitting.
     */
    @Override
    public @Nullable String[] getASMTransformerClass() {
        try {
            org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry.install();
            // The recorded-list probe boundary (E5 seat C, Neon E4 ruling 2026-11-28): the model path asks whether a
            // list holds recorded commands, and which list a replay is executing, through this read-only predicate
            // instead of reaching into the capture package. The backing store is the converter's display-list
            // manager, installed here at the composition root (re-pointed from the stub's ledger at E4-b2,
            // NEON door ruling 2026-11-28 point 4); the contract does not change.
            org.soutalab.celtium.core.state.RecordedListProbes.install(new org.soutalab.celtium.core.state.RecordedListProbe() {
                @Override
                public boolean hasRecordedList(int listId) {
                    return listId > 0
                            && org.soutalab.celtium.glcompat.DisplayListManager.displayListExists(listId);
                }

                @Override
                public int executingListId() {
                    return org.soutalab.celtium.glcompat.DisplayListManager.getCurrentRenderingList();
                }
            });
            // The terrain backend needs the light map's texture name and cannot ask GL for it: 1.12.2 binds it
            // through GlStateManager.bindTexture, which skips the GL call when its cache already holds the name,
            // so the stub never sees it and every lightmapped batch was refused with id=-1. The object that owns
            // the name answers instead.
            org.soutalab.celtium.core.CeltiumLightmapIdInstaller.install();
            org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry.installFirstCapabilities();
        } catch (Throwable error) {
            org.taumc.celeritas.mixin.CeleritasVintageMixinPlugin.LOGGER.warn(
                    "CELTIUM_GLSTUB early capabilities install failed: {}", error.toString());
        }

        return new String[] {"org.soutalab.celtium.core.CeltiumGllessWindowTransformer",
                "org.soutalab.celtium.core.CeltiumGllessContextTermsTransformer",
                "org.soutalab.celtium.core.CeltiumGllessNativeTransformer",
                "org.soutalab.celtium.core.CeltiumGllessSplashTransformer",
                "org.soutalab.celtium.core.CeltiumSdlLogTransformer",
                "org.soutalab.celtium.core.CeltiumGllessSdlSwapTransformer",
                "org.soutalab.celtium.core.CeltiumGllessWindowGlTransformer"};
    }

    @Override
    public @Nullable String getModContainerClass() {
        return null;
    }

    @Override
    public @Nullable String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> map) {
        Object loader = map.get("classLoader");
        CeltiumCompetitors.check(loader instanceof ClassLoader cl ? cl : CeleritasLoadingPlugin.class.getClassLoader());
    }

    @Override
    public @Nullable String getAccessTransformerClass() {
        return null;
    }

    @Override
    public List<String> getMixinConfigs() {
        // The patch-failure recorder (item 356-C) is registered before any config is named, so a mixin that
        // fails while the first config is prepared is still recorded into the patch ledger for the next
        // launch. Registration must never cost the launch its configs: if it fails, the configs are still
        // returned and patch failures simply go unrecorded, exactly as before the handler existed.
        try {
            org.spongepowered.asm.mixin.Mixins.registerErrorHandlerClass(
                    CeltiumMixinErrorHandler.class.getName());
        } catch (Throwable error) {
            org.taumc.celeritas.mixin.CeleritasVintageMixinPlugin.LOGGER.warn(
                    "Failed to register the celtium mixin error handler; patch failures will not be recorded: {}",
                    error.toString());
        }
        return Collections.singletonList("mixins.celeritas.json");
    }
}
