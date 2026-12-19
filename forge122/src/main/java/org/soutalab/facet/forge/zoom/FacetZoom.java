package org.soutalab.facet.forge.zoom;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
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
 * touches FOV, mouse sensitivity, scroll input, or cinematic camera state.
 */
public final class FacetZoom {
    public static final int DEFAULT_KEY_CODE = Keyboard.KEY_NONE;
    public static final String KEY_DESCRIPTION = "key.facet.zoom";
    public static final String KEY_CATEGORY = "key.categories.misc";

    private static final FacetZoomState STATE = new FacetZoomState();
    private static KeyBinding zoomKey;
    private static long lastFrameNanos = 0L;
    private static final FacetZoomState.SensitivityOverride SENSITIVITY_OVERRIDE =
            new FacetZoomState.SensitivityOverride();
    private static final FacetZoomState.SmoothCameraOverride SMOOTH_CAMERA_OVERRIDE =
            new FacetZoomState.SmoothCameraOverride();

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

    public static boolean isActivelyZooming() {
        return STATE.isActivelyZooming();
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
            restoreOverridesIfNeeded();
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

        if (screenOpen || !windowActive) {
            // A screen (options included) or a focus loss must never observe
            // the scaled/forced settings values: an options save from here
            // would persist them into options.txt (#2256). The FOV decay
            // behind the screen is unaffected; if zoom is still decaying
            // when the screen closes, the override re-engages from the
            // then-current (possibly just-edited) base.
            restoreOverridesIfNeeded();
        } else {
            updateCinematicCamera(mc, settings.cinematicCamera && STATE.isActivelyZooming());
            updateMouseSensitivity(mc, STATE.sensitivityMultiplier());
        }
        return STATE.applyFov(baseFov, true);
    }

    private static void updateMouseSensitivity(Minecraft mc, float multiplier) {
        if (mc == null || mc.gameSettings == null) {
            return;
        }
        if (multiplier < 0.9999f) {
            mc.gameSettings.mouseSensitivity =
                    SENSITIVITY_OVERRIDE.apply(mc.gameSettings.mouseSensitivity, multiplier);
        } else {
            restoreSensitivityIfNeeded(mc);
        }
    }

    private static void updateCinematicCamera(Minecraft mc, boolean wantCinematic) {
        if (mc == null || mc.gameSettings == null) {
            return;
        }
        if (wantCinematic) {
            mc.gameSettings.smoothCamera = SMOOTH_CAMERA_OVERRIDE.apply(mc.gameSettings.smoothCamera);
        } else {
            restoreCinematicIfNeeded(mc);
        }
    }

    private static void restoreOverridesIfNeeded() {
        Minecraft mc = Minecraft.getMinecraft();
        restoreCinematicIfNeeded(mc);
        restoreSensitivityIfNeeded(mc);
    }

    private static void restoreCinematicIfNeeded(Minecraft mc) {
        if (!SMOOTH_CAMERA_OVERRIDE.isActive()) {
            return;
        }
        if (mc != null && mc.gameSettings != null) {
            // Release only restores over the exact value zoom last wrote;
            // an intervening toggle is kept (#2256).
            mc.gameSettings.smoothCamera = SMOOTH_CAMERA_OVERRIDE.release(mc.gameSettings.smoothCamera);
        } else {
            SMOOTH_CAMERA_OVERRIDE.clear();
        }
    }

    private static void restoreSensitivityIfNeeded(Minecraft mc) {
        if (!SENSITIVITY_OVERRIDE.isActive()) {
            return;
        }
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.mouseSensitivity =
                    SENSITIVITY_OVERRIDE.release(mc.gameSettings.mouseSensitivity);
        } else {
            SENSITIVITY_OVERRIDE.clear();
        }
    }

    /**
     * Scroll-wheel zoom adjustment plus override-lifecycle restore hooks.
     * Scroll: adjusts zoom magnification via mouse wheel while actively
     * zooming (NEON-FEATURE-TRIO-RULING §3.3); never intercepts scroll
     * events unless zoom is enabled, bound, and currently held.
     */
    /**
     * Whether a wheel event adjusts the zoom (and is consumed): only while a zoom is active and
     * no screen is open. The zoom state only decays through the per-frame FOV call, which does not
     * run behind a paused game's menus, so the "actively zooming" flag can stay set there: without
     * the screen test the wheel in the pause or options menu was cancelled and stepped the factor.
     */
    static boolean scrollAdjustsZoom(boolean activelyZooming, boolean screenOpen, int dwheel) {
        return dwheel != 0 && activelyZooming && !screenOpen;
    }

    public static final class Listener {
        @SubscribeEvent
        public void onMouseScroll(MouseEvent event) {
            if (event == null) {
                return;
            }
            Minecraft client = Minecraft.getMinecraft();
            boolean screenOpen = client == null || client.currentScreen != null;
            if (!scrollAdjustsZoom(STATE.isActivelyZooming(), screenOpen, event.getDwheel())) {
                return;
            }
            FacetConfig config;
            try {
                config = FacetMod.options();
            } catch (Throwable ignored) {
                return;
            }
            if (config == null || config.zoom == null || !config.zoom.enabled) {
                return;
            }
            config.zoom.zoomFactor = FacetZoomState.scrollZoom(config.zoom.zoomFactor, event.getDwheel());
            event.setCanceled(true);
        }

        /**
         * A screen opening (options included) must not observe the scaled /
         * forced settings values, or an options save persists them (#2256).
         * Restoring here covers the paused case where no further FOV call
         * runs behind the screen.
         */
        @SubscribeEvent
        public void onGuiOpen(GuiOpenEvent event) {
            if (event != null && event.getGui() != null) {
                restoreOverridesIfNeeded();
            }
        }

        /**
         * Disconnect / world unload: no further FOV call will restore the
         * overrides, so restore now instead of leaving scaled values at
         * the title screen (#2256), and drop any stale zoom state.
         */
        @SubscribeEvent
        public void onWorldUnload(WorldEvent.Unload event) {
            if (event != null && event.getWorld() != null && event.getWorld().isRemote) {
                restoreOverridesIfNeeded();
                STATE.reset();
                lastFrameNanos = 0L;
            }
        }

    }
}
