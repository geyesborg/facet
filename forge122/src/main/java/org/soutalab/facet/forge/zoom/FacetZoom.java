package org.soutalab.facet.forge.zoom;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;
import org.soutalab.facet.FacetMod;
import org.soutalab.facet.forge.ui.FacetConfig;

/**
 * Built-in OptiFine-style FOV zoom controller (R-92).
 *
 * <p>Disabled by default ({@code FacetConfig.ZoomSettings.enabled == false}) with an
 * unbound default keybind ({@link Keyboard#KEY_NONE}). Unless the player explicitly
 * enables zoom and binds a key, this class is a zero-side-effect no-op and never
 * touches FOV, mouse sensitivity, or cinematic camera state.
 */
public final class FacetZoom {
    public static final int DEFAULT_KEY_CODE = Keyboard.KEY_NONE;
    public static final String KEY_DESCRIPTION = "key.facet.zoom";
    public static final String KEY_CATEGORY = "key.categories.misc";

    private static final FacetZoomState STATE = new FacetZoomState();
    private static KeyBinding zoomKey;
    private static long lastFrameNanos = 0L;
    private static boolean cinematicOverridden = false;
    private static boolean savedSmoothCamera = false;

    private FacetZoom() {
    }

    public static synchronized void registerKeyBinding() {
        if (zoomKey != null) {
            return;
        }
        zoomKey = new KeyBinding(KEY_DESCRIPTION, DEFAULT_KEY_CODE, KEY_CATEGORY);
        ClientRegistry.registerKeyBinding(zoomKey);
    }

    public static KeyBinding keyBinding() {
        return zoomKey;
    }

    /**
     * Hooked from {@code EntityRendererMixin} at {@code getFOVModifier} {@code RETURN},
     * strictly before {@code applyDerivedProjection} so Lane 1 frustum culling, Lane 2
     * non-terrain culling, and pack {@code gbufferProjection} all share one zoomed FOV.
     */
    public static float applyZoomFov(float baseFov, boolean useFovSetting) {
        if (!useFovSetting) {
            return baseFov;
        }
        FacetConfig config;
        try {
            config = FacetMod.options();
        } catch (Throwable ignored) {
            return baseFov;
        }
        FacetConfig.ZoomSettings settings = config != null ? config.zoom : null;
        KeyBinding key = zoomKey;
        if (settings == null || !settings.enabled || key == null || key.getKeyCode() == Keyboard.KEY_NONE) {
            restoreCinematicIfNeeded();
            STATE.reset();
            lastFrameNanos = 0L;
            return baseFov;
        }

        Minecraft mc = Minecraft.getMinecraft();
        boolean screenOpen = mc == null || mc.currentScreen != null;
        boolean windowActive;
        try {
            windowActive = Display.isCreated() && Display.isActive();
        } catch (Throwable ignored) {
            windowActive = true;
        }
        boolean keyDown = !screenOpen && key.isKeyDown();

        long now = System.nanoTime();
        float dtSeconds = lastFrameNanos == 0L ? 0.0f : (now - lastFrameNanos) * 1.0e-9f;
        lastFrameNanos = now;

        STATE.update(
                true,
                true,
                keyDown,
                screenOpen,
                windowActive,
                settings.zoomFactor,
                settings.smoothZoom,
                dtSeconds);

        updateCinematicCamera(mc, settings.cinematicCamera && STATE.isActivelyZooming());
        return STATE.applyFov(baseFov, true);
    }

    private static void updateCinematicCamera(Minecraft mc, boolean wantCinematic) {
        if (mc == null || mc.gameSettings == null) {
            return;
        }
        if (wantCinematic) {
            if (!cinematicOverridden) {
                savedSmoothCamera = mc.gameSettings.smoothCamera;
                cinematicOverridden = true;
            }
            mc.gameSettings.smoothCamera = true;
        } else {
            restoreCinematicIfNeeded();
        }
    }

    private static void restoreCinematicIfNeeded() {
        if (!cinematicOverridden) {
            return;
        }
        cinematicOverridden = false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.smoothCamera = savedSmoothCamera;
        }
    }
}
