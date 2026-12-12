package org.soutalab.facet.core.nativecomp;

import java.util.Objects;

import org.soutalab.facet.core.DebugProps;

/**
 * Guard gate for the hybrid native title-screen panorama (#1609 step 1, successor of #1561).
 *
 * <p>Native panorama engages only when every guard in #1609's "Compatibility guards
 * (non-negotiable)" list holds. Any failure declines to the existing capture path for
 * that frame, with no visible difference: capture remains the universal fallback and
 * no surface becomes native-only. The guards, in evaluation order:
 *
 * <ol>
 *   <li><b>Opt-out</b> — {@code facet.native.panorama=false} (registered in
 *       {@code FacetDebugFlags}) declines unconditionally.</li>
 *   <li><b>Exact-screen</b> — the current screen must be the exact vanilla
 *       {@code GuiMainMenu} class. The caller passes the result of an identity
 *       comparison ({@code screen.getClass() == GuiMainMenu.class}); subclasses and
 *       replacements decline. This is what keeps CustomMainMenu / FancyMenu /
 *       modpack menus on capture, unchanged.</li>
 *   <li><b>Foreign-patch</b> — if another mod has patched the panorama render path
 *       (the {@code panoramaForeign()} pattern from #1609's existence proof), decline.
 *       Detection must be conservative: when in doubt, the caller reports patched.</li>
 *   <li><b>Resource</b> — all six panorama faces must be loaded through the normal
 *       resource system (so resource packs swapping faces keep working). A resource
 *       reload (generation change) invalidates native state exactly as it invalidates
 *       mirrors: the frame on which the generation moves declines, and the gate
 *       re-arms only once the caller confirms the faces are loaded at the new
 *       generation.</li>
 *   <li><b>Frame-reader honesty</b> — if a consumer needs to read back the panorama
 *       texture/FBO and the hybrid render-into-same-target guarantee is not in place
 *       for this frame, decline. Native output must land in the same target capture
 *       would have produced, at the same frame point (panorama before logo/buttons),
 *       with depth/blend/colour state restored — the ordering contract whose violation
 *       produced the #955/#1178 family of menu presentation failures.</li>
 * </ol>
 *
 * <p>When all guards pass, a frame whose {@code panoramaTimer} is unchanged since the
 * last native render is skipped entirely ({@link Decision#SKIP_UNCHANGED}): the
 * panorama is static geometry under a frozen timer, so re-rendering it is pure cost —
 * the same skip the #1609 existence proof performs.
 *
 * <p>This class is the pure decision core: it has no Minecraft, GL or Vulkan
 * dependency, so the guard discipline is unit-testable without a runtime. The Vulkan
 * recording that consumes {@link Decision#RENDER} (see {@link NativePanoramaPlan})
 * is a separate step; until it lands and the 240 Hz A/B + #1178 presentation leg
 * accepts it, nothing here makes the native path reachable in production.
 */
public final class PanoramaNativeGate {

    /** Outcome of one frame's guard evaluation. */
    public enum Decision {
        /** Guards pass and the timer moved: record the native plan this frame. */
        RENDER,
        /** Guards pass but {@code panoramaTimer} is unchanged: reuse the last result. */
        SKIP_UNCHANGED,
        /** At least one guard failed: the capture path runs this frame, unchanged. */
        DECLINE_CAPTURE
    }

    /** Why a frame declined (or {@link #NONE} when it did not). */
    public enum DeclineReason {
        NONE,
        OPTED_OUT,
        NOT_EXACT_VANILLA_SCREEN,
        FOREIGN_PATCH,
        FACES_NOT_LOADED,
        RESOURCE_RELOAD_INVALIDATED,
        FRAME_READER_UNGUARANTEED
    }

    /** Immutable result of {@link #evaluate(FrameFacts)}. */
    public static final class Result {
        private final Decision decision;
        private final DeclineReason reason;

        private Result(Decision decision, DeclineReason reason) {
            this.decision = decision;
            this.reason = reason;
        }

        public Decision decision() {
            return decision;
        }

        public DeclineReason reason() {
            return reason;
        }

        public boolean declined() {
            return decision == Decision.DECLINE_CAPTURE;
        }
    }

    /**
     * The per-frame facts the caller collects. {@code exactVanillaScreen} must be an
     * identity (==) class comparison performed by the caller against the real
     * {@code GuiMainMenu} class, never a name or instanceof check: a subclass with the
     * same simple name, or a replacement screen, must not engage native.
     */
    public static final class FrameFacts {
        private final boolean nativeEnabled;
        private final boolean exactVanillaScreen;
        private final boolean foreignPatchDetected;
        private final int facesLoaded;
        private final long resourceGeneration;
        private final boolean frameReaderGuaranteed;
        private final int panoramaTimer;

        public FrameFacts(boolean nativeEnabled, boolean exactVanillaScreen,
                          boolean foreignPatchDetected, int facesLoaded,
                          long resourceGeneration, boolean frameReaderGuaranteed,
                          int panoramaTimer) {
            this.nativeEnabled = nativeEnabled;
            this.exactVanillaScreen = exactVanillaScreen;
            this.foreignPatchDetected = foreignPatchDetected;
            this.facesLoaded = facesLoaded;
            this.resourceGeneration = resourceGeneration;
            this.frameReaderGuaranteed = frameReaderGuaranteed;
            this.panoramaTimer = panoramaTimer;
        }

        public boolean nativeEnabled() { return nativeEnabled; }
        public boolean exactVanillaScreen() { return exactVanillaScreen; }
        public boolean foreignPatchDetected() { return foreignPatchDetected; }
        public int facesLoaded() { return facesLoaded; }
        public long resourceGeneration() { return resourceGeneration; }
        public boolean frameReaderGuaranteed() { return frameReaderGuaranteed; }
        public int panoramaTimer() { return panoramaTimer; }
    }

    /** Resource locations of the six vanilla panorama faces, in vanilla order. */
    public static final String[] FACE_RESOURCES = {
            "textures/gui/title/background/panorama_0.png",
            "textures/gui/title/background/panorama_1.png",
            "textures/gui/title/background/panorama_2.png",
            "textures/gui/title/background/panorama_3.png",
            "textures/gui/title/background/panorama_4.png",
            "textures/gui/title/background/panorama_5.png",
    };

    public static final int FACE_COUNT = 6;

    private long armedGeneration = Long.MIN_VALUE;
    private boolean hasRendered;
    private int lastRenderedTimer;

    /**
     * Evaluates the guards for one frame. Reload handling: the first frame seen at a
     * new resource generation declines with {@link DeclineReason#RESOURCE_RELOAD_INVALIDATED}
     * and arms the gate at that generation, so a subsequent frame with all faces loaded
     * may engage — mirroring how a reload invalidates texture mirrors before reuse.
     */
    public Result evaluate(FrameFacts facts) {
        Objects.requireNonNull(facts, "facts");
        if (!facts.nativeEnabled()) {
            return decline(DeclineReason.OPTED_OUT);
        }
        if (!facts.exactVanillaScreen()) {
            return decline(DeclineReason.NOT_EXACT_VANILLA_SCREEN);
        }
        if (facts.foreignPatchDetected()) {
            return decline(DeclineReason.FOREIGN_PATCH);
        }
        if (facts.resourceGeneration() != armedGeneration) {
            armedGeneration = facts.resourceGeneration();
            hasRendered = false;
            return decline(DeclineReason.RESOURCE_RELOAD_INVALIDATED);
        }
        if (facts.facesLoaded() < FACE_COUNT) {
            return decline(DeclineReason.FACES_NOT_LOADED);
        }
        if (!facts.frameReaderGuaranteed()) {
            return decline(DeclineReason.FRAME_READER_UNGUARANTEED);
        }
        if (hasRendered && facts.panoramaTimer() == lastRenderedTimer) {
            return new Result(Decision.SKIP_UNCHANGED, DeclineReason.NONE);
        }
        hasRendered = true;
        lastRenderedTimer = facts.panoramaTimer();
        return new Result(Decision.RENDER, DeclineReason.NONE);
    }

    private static Result decline(DeclineReason reason) {
        return new Result(Decision.DECLINE_CAPTURE, reason);
    }

    /** Reads the opt-out property; default is enabled (guards still gate every frame). */
    public static boolean nativeEnabledFromProperty() {
        return DebugProps.bool("facet.native.panorama", true);
    }
}
