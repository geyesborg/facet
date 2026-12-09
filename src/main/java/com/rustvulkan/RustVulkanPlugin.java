package com.rustvulkan;

import java.util.Map;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/**
 * Launch-time entry point. The Rust window must exist before any Java-side
 * rendering — including Forge's splash — because it becomes the only surface
 * once the GL window is gone. {@code injectData} runs while LaunchWrapper is
 * still setting up, before {@code Minecraft} creates its display.
 */
public final class RustVulkanPlugin implements IFMLLoadingPlugin {

    public RustVulkanPlugin() {
        // A file named rustvulkan-disable in the game directory switches the
        // renderer off exactly like -Drustvulkan.disable=true: a vanilla
        // reference run of the same instance without editing its JVM arguments.
        if (new java.io.File("rustvulkan-disable").exists()) {
            System.setProperty("rustvulkan.disable", "true");
        }
    }

    @Override
    public String[] getASMTransformerClass() {
        return new String[] {"com.rustvulkan.GlTransform"};
    }

    @Override
    public void injectData(Map<String, Object> data) {
        // Server launches never own a window; NativeRender already no-ops on failure.
        if ("fmlserver".equals(data.get("launchTarget"))) {
            return;
        }
        try {
            if (NativeRender.load()) {
                NativeRender.start();
                // Splash textures before anything else can produce records —
                // the first native frame then has font/logo/anvil instead of
                // waiting on mod construction.
                StartupAssets.emit();
                LoadingScreen.start(data.get("mcLocation") instanceof java.io.File dir ? dir : null);
            }
        } catch (Throwable t) {
            // Never block game launch on the renderer.
            t.printStackTrace();
        }
    }
}
