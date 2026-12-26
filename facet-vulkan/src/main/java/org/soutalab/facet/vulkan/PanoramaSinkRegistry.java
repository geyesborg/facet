package org.soutalab.facet.vulkan;

import java.util.Objects;

/**
 * Live-context registry for the native panorama sink (#1609 step 3).
 *
 * <p>The forge wiring needs a {@link VulkanContext} to construct the
 * production panorama sink, but the context is created inside the backend
 * bootstrap ({@code FrameCoordinator}) and no existing accessor exposes it
 * across the module boundary. The bootstrap notes the context here at
 * backend install; the wiring reads it when the main menu first draws.
 * Cleared never: a renderer reload creates a new context and overwrites.
 */
public final class PanoramaSinkRegistry {

    private static volatile VulkanContext liveContext;

    private PanoramaSinkRegistry() {
    }

    public static void noteLiveContext(VulkanContext context) {
        liveContext = Objects.requireNonNull(context, "context");
    }

    /** The most recently installed backend's context, or null before install. */
    public static VulkanContext liveContext() {
        return liveContext;
    }
}
