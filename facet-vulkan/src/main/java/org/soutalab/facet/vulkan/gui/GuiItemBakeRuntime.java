package org.soutalab.facet.vulkan.gui;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Static runtime coordinator for the GUI item bake cache (issue #429, Polydium Candidate 1),
 * mirroring {@link org.soutalab.facet.vulkan.hud.HudCacheRuntime}'s OFF guarantee and seat wiring.
 * <p>
 * Default OFF: enabled only when {@code -Dfacet.debug.probes=facet.guiItemBakeCache} is supplied
 * (or overridden via {@link #setEnabledOverride(Boolean)}). While OFF, {@link #isActive()} returns
 * {@code false} on its first branch and no {@link GuiItemBakeCache} instance is allocated.
 * <p>
 * Presentation safety: {@link #isActive()} requires both the enable flag <em>and</em> a wired
 * {@link BakeSeat} reporting {@link BakeSeat#canBake()}, so the Forge controller never cancels
 * {@code RenderItem.renderItemModelIntoGUI} without a live atlas target ready to blit.
 */
public final class GuiItemBakeRuntime {

    /**
     * Recorder-side seat owning the GPU atlas target for baked GUI item cells.
     * Production implementations redirect Lane 2 GUI draws into the cell's viewport on a miss and
     * emit a single textured quad on a hit; tests supply a recording fake.
     */
    public interface BakeSeat {
        /** {@return whether the atlas target is allocated and ready to bake/blit}. */
        boolean canBake();

        /**
         * Begins redirecting GUI item draws into {@code slotIndex} at {@code cellPixels x cellPixels}.
         *
         * @return {@code true} if the redirect engaged; {@code false} to fall back to live drawing
         */
        boolean beginBakeCell(int slotIndex, int cellPixels);

        /** Ends redirection for {@code slotIndex} and restores the main target. */
        void endBakeCell(int slotIndex);

        /** Emits one textured quad sampling the baked cell into the active GUI pass. */
        void blitBakedCell(int slotIndex, float u0, float v0, float u1, float v1,
                           int x, int y, int width, int height);

        /** Clears/invalidates the GPU atlas contents after a reload, pack switch, or scale change. */
        void clearAtlas();
    }

    private static final boolean PROBE_ENABLED =
            FacetDebugFlags.probeBool("facet.guiItemBakeCache");

    private static volatile Boolean enabledOverride;
    private static volatile BakeSeat bakeSeat;
    private static GuiItemBakeCache cache;

    private GuiItemBakeRuntime() {
    }

    /** {@return whether the GUI item bake cache is enabled by probe or override}. */
    public static boolean isEnabled() {
        Boolean override = enabledOverride;
        return override != null ? override.booleanValue() : PROBE_ENABLED;
    }

    /** {@return whether a live {@link BakeSeat} is currently registered}. */
    public static boolean isSeatWired() {
        return bakeSeat != null;
    }

    /**
     * {@return whether the cache may intercept and skip GUI item draws}: enabled, seat registered,
     * and the seat reports ready.
     */
    public static boolean isActive() {
        if (!isEnabled()) {
            return false;
        }
        BakeSeat seat = bakeSeat;
        return seat != null && seat.canBake();
    }

    /** Overrides the enable switch (for tests or future settings wiring). Pass {@code null} to restore probe default. */
    public static synchronized void setEnabledOverride(Boolean enabled) {
        enabledOverride = enabled;
        if (!isEnabled() && cache != null) {
            cache.invalidateAll();
            BakeSeat seat = bakeSeat;
            if (seat != null) {
                seat.clearAtlas();
            }
            cache = null;
        }
    }

    /** Registers or unregisters ({@code null}) the recorder-side {@link BakeSeat}. */
    public static synchronized void registerSeat(BakeSeat seat) {
        bakeSeat = seat;
        if (seat == null && cache != null) {
            cache.invalidateAll();
        }
    }

    /** {@return the currently registered seat, or {@code null}}. */
    public static BakeSeat seat() {
        return bakeSeat;
    }

    /** {@return the lazily created {@link GuiItemBakeCache} when enabled, or {@code null} when OFF}. */
    public static GuiItemBakeCache cacheOrNull() {
        if (!isEnabled()) {
            return null;
        }
        GuiItemBakeCache current = cache;
        if (current == null) {
            current = new GuiItemBakeCache();
            cache = current;
        }
        return current;
    }

    /** Invalidates the cache and notifies the wired seat (called on resource reload or pack switch). */
    public static void invalidateAll() {
        GuiItemBakeCache current = cache;
        if (current != null) {
            current.invalidateAll();
        }
        BakeSeat seat = bakeSeat;
        if (seat != null) {
            seat.clearAtlas();
        }
    }

    /** {@return the current cache snapshot, or {@code null} when the cache has not been allocated}. */
    public static GuiItemBakeCache.Snapshot snapshotOrNull() {
        GuiItemBakeCache current = cache;
        return current == null ? null : current.snapshot();
    }
}
