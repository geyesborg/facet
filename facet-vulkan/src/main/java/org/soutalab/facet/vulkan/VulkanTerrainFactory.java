package org.soutalab.facet.vulkan;

import java.util.List;

/**
 * Selection entry point for the Vulkan renderer. Resolved reflectively at window creation
 * ({@code MinecraftMixin}) so that an environment without usable Vulkan bindings fails cleanly
 * with stated diagnostic reasons rather than an uncaught linkage error.
 * <p>
 * Facet runs exclusively on a GL-less Vulkan 1.3 window; no OpenGL rendering fallback exists.
 * Fail-closed here means returning {@code null} with stated reasons (leaving no renderer
 * installed) rather than installing a half-initialized renderer or silently changing which GPU
 * renders the world.
 */
public final class VulkanTerrainFactory {

    private VulkanTerrainFactory() {
    }

    /**
     * Creates the renderer at window creation, so the menu, the loading screens and every GUI-only frame have someone
     * to draw them and someone to present them.
     * <p>
     * Under the GL-less window those frames used to reach nobody: the stub decoded their draws and handed them to an
     * empty {@code FacetBackends}, and the swap point's present only fires when a backend is installed - measured
     * as 524,288 decoded draws refused with "no terrain backend is installed" while the user saw a window with nothing
     * in it. The checks are the same ones the world path makes, minus the two that describe terrain (the render pass
     * configuration and the fog service), because there is no terrain yet: the pipelines are built per pass on first
     * use, and the UI render pass this path draws with already exists for the no-terrain-pass frame.
     * <p>
     * Fail-closed like the world path: a stated reason and {@code null} rather than a half-created renderer.
     */
    public static FacetBackend createForWindow(List<String> reasons) {
        String availabilityProblem = VulkanContext.availabilityProblem();
        if (availabilityProblem != null) {
            reasons.add(availabilityProblem);
            return null;
        }
        FacetBackend current = FacetBackends.current();
        if (current != null) {
            reasons.add("a terrain backend is already installed");
            return null;
        }
        VulkanContext context = null;
        try {
            context = VulkanContext.create("Facet window renderer");
            VulkanBackendAdapter backend = VulkanBackendAdapter.createForWindow(context);
            return backend;
        } catch (RuntimeException | LinkageError error) {
            if (context != null) {
                context.delete();
            }
            reasons.add("Vulkan device creation failed at window creation: " + error.getClass().getSimpleName()
                    + ": " + error.getMessage());
            return null;
        }
    }
}
