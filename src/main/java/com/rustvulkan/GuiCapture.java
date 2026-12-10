/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.math.Vec3d;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.gl.GlStream;
import com.rustvulkan.mixin.ParticleAccessor;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/**
 * Captures the GUI/overlay pass as ordered draw and clear commands for Rust.
 *
 * <p>The pass is scoped by {@code EntityRenderer.updateCameraAndRender}: it begins at
 * {@code setupOverlayRendering} (which itself clears depth) and stays open until the
 * render-tick END frame boundary, so HUD, screens, Forge's drawScreen and the toast
 * overlay are all covered while world/entity rendering is not. Each
 * {@code Tessellator.draw} inside the scope becomes a retained dynamic mesh plus a
 * {@code TAG_GUI_DRAW} record carrying the fixed-function state verbatim;
 * {@code GlStateManager.clear} becomes a {@code TAG_GUI_CLEAR} record. Vanilla keeps
 * drawing — this is capture only until replacement is verified.
 */
public final class GuiCapture {

    // gui.rs draw flags.
    private static final int NORMALIZE = 1;
    private static final int RESCALE = 2;
    private static final int FLAT = 4;
    private static final int SCISSOR = 8;
    // gui.rs texture stage flags.
    private static final int TEXTURE_ENABLED = 1;
    private static final int TEXTURE_RGB = 2;
    /** Vanilla enchant-glint texture sweeps; Rust replays them on its own
     * clock, so a GUI that would otherwise differ every frame can stay
     * "still". Bits must match GLINT_A/GLINT_B in native/src/gui.rs. */
    private static final int GLINT_A = 4;
    private static final int GLINT_B = 8;

    private static final int GL_TEXTURE_ENV = 0x2300;
    private static final int GL_TEXTURE_ENV_MODE = 0x2200;
    private static final int GL_TEXTURE_ENV_COLOR = 0x2201;
    private static final int GL_COMBINE_RGB = 0x8571;
    private static final int GL_COMBINE_ALPHA = 0x8572;
    private static final int GL_SOURCE0_RGB = 0x8580;
    private static final int GL_SOURCE1_RGB = 0x8581;
    private static final int GL_SOURCE2_RGB = 0x8582;
    private static final int GL_SOURCE0_ALPHA = 0x8588;
    private static final int GL_SOURCE1_ALPHA = 0x8589;
    private static final int GL_SOURCE2_ALPHA = 0x858A;
    private static final int GL_OPERAND0_RGB = 0x8590;
    private static final int GL_OPERAND1_RGB = 0x8591;
    private static final int GL_OPERAND2_RGB = 0x8592;
    private static final int GL_OPERAND0_ALPHA = 0x8598;
    private static final int GL_OPERAND1_ALPHA = 0x8599;
    private static final int GL_OPERAND2_ALPHA = 0x859A;
    private static final int GL_RGB_SCALE = 0x8573;
    private static final int GL_ALPHA_SCALE = 0x0D1C;
    private static final int GL_COMBINE = 0x8570;
    private static final int GL_MODULATE = 0x2100;
    private static final int GL_REPLACE = 0x1E01;
    private static final int GL_DECAL = 0x2101;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_ADD = 0x0104;
    private static final int GL_TEXTURE = 0x1702;
    private static final int GL_PREVIOUS = 0x8578;
    private static final int GL_CONSTANT = 0x8576;
    private static final int GL_PRIMARY_COLOR = 0x8577;
    private static final int GL_SRC_COLOR = 0x0300;
    private static final int GL_SRC_ALPHA = 0x0302;

    private static final FloatBuffer FLOATS = BufferUtils.createFloatBuffer(16);
    private static final IntBuffer INTS = BufferUtils.createIntBuffer(16);
    private static final DoubleBuffer DOUBLES = BufferUtils.createDoubleBuffer(4);
    private static final FloatBuffer ENV_COLOR = BufferUtils.createFloatBuffer(4);

    private static FeedBuffer feed;
    private static boolean active;
    /** Set when a HUD or screen scope re-records (redraws) this frame instead
     * of replaying the retention. The Java-owned probe reads it to distinguish
     * "nothing emitted because the frame was retained" (skip presenting — the
     * swapchain keeps the last frame) from "rendered but genuinely empty"
     * (F1-hidden HUD — must present blank). Without it the probe presents a
     * blank frame every retained frame and the window strobes. */
    private static volatile boolean guiRedrew;

    /** Reads and clears the redraw flag — called once per probe frame, on the
     * same client thread that sets it. */
    public static boolean consumeGuiRedrew() {
        boolean redrew = guiRedrew;
        guiRedrew = false;
        return redrew;
    }

    /** Set whenever a HUD or screen scope ran this frame, redrawn or replayed.
     * A frame with neither (F1 hides the HUD and no screen is open) never sets
     * {@link #guiRedrew}, so the probe would stop presenting and the window
     * would freeze; the probe paces such world-only frames itself. */
    private static boolean guiScoped;

    public static boolean consumeGuiScoped() {
        boolean scoped = guiScoped;
        guiScoped = false;
        return scoped;
    }

    /** The frame pacer decided this game frame is one that gets presented:
     * the retained HUD and screens redraw in it whatever their own clocks say
     * (a few microseconds of jitter between the two clocks would otherwise
     * keep the old HUD, and the frame would be rendered and then dropped). */
    private static boolean frameDue;

    public static void frameDue(boolean due) {
        frameDue = due;
    }

    public static boolean frameDue() {
        return frameDue;
    }

    /** The retained-GUI redraw interval (the display's frame time), also the
     * probe's pace for frames no GUI scope drives. */
    public static long redrawIntervalNanos() {
        return screenIntervalNanos < 0 ? screenInterval() : screenIntervalNanos;
    }
    /** A draw-slot table: stable native mesh handles (one per slot, so
     * unchanged GUI geometry is retained) and the per-slot replay cache. The
     * retained screen has its own table, so frames that replay it neither
     * retire its meshes nor let other draws reuse its slots. */
    private static final class Slots {
        final List<EntityCapture.DynamicMesh> meshes = new ArrayList<>();
        final List<DrawCache> cache = new ArrayList<>();
        int draws;

        /** Retires the slots this pass didn't reach and restarts the count. */
        void finish(FeedBuffer feed) {
            if (feed != null) {
                for (int i = draws; i < meshes.size(); i++) {
                    meshes.get(i).retire(feed);
                    if (i < cache.size()) {
                        cache.get(i).record = false;
                    }
                }
            }
            draws = 0;
        }

        void clear() {
            meshes.clear();
            cache.clear();
            draws = 0;
        }
    }

    private static final Slots FRAME_SLOTS = new Slots();
    private static final Slots SCREEN_SLOTS = new Slots();
    private static final Slots HUD_SLOTS = new Slots();
    private static Slots slots = FRAME_SLOTS;
    /** Per-slot cached draw record + state probe: when this frame's geometry is
     * unchanged and a small set of representative GL values matches, the previous
     * record payload is re-emitted verbatim instead of re-querying the full
     * fixed-function state (~60 glGet calls per draw). Probe mismatches and
     * geometry changes take the full path — a field a probe misses could stay
     * stale for a draw, so probes favour fields that typically mutate per draw. */

    /** Immediate-mode capture: FontRenderer draws each glyph through raw
     * {@code glBegin(GL_TRIANGLE_STRIP)}, bypassing Tessellator entirely. While the
     * GUI scope is active the per-vertex state (position, tex coord, colour, normal)
     * is accumulated and emitted as an ordinary GUI draw at {@code glEnd}. */
    private static final int MAX_IM_VERTICES = 1 << 16;
    private static final int IM_FLOATS = 12; // pos 3 + uv 2 + color 4 + normal 3
    /** Non-null while a suppressed scope runs: GL calls execute (and are
     * captured) but the vanilla framebuffer write is masked. See {@link VanillaOff}. */
    private static String suppress;
    private static boolean imActive;
    private static int imMode;
    private static int imCount;
    private static float[] imVertices = new float[IM_FLOATS * 256];
    private static final float[] imTex = new float[2];
    private static final float[] imColor = { 1.0f, 1.0f, 1.0f, 1.0f };
    private static final float[] imNormal = { 0.0f, 0.0f, 1.0f };

    /** Tracked current colour/normal — the entity paths read these instead of
     * GL_CURRENT_*, same as the probe and draw records. */
    static float[] imColorValues() {
        return imColor;
    }

    static float[] imNormalValues() {
        return imNormal;
    }

    /** The client thread, which owns the feed and all capture state ({@link #attach}). */
    private static volatile Thread owner;

    /** True on any other thread — a mod's shared-context GL thread must not write
     * the shared feed/im state, or it tears the record stream. Every
     * shared-state/feed-writing entry point no-ops then. */
    static boolean foreign() {
        Thread client = owner;
        return client != null && Thread.currentThread() != client;
    }

    private GuiCapture() {
    }

    static void attach(FeedBuffer target) {
        owner = Thread.currentThread();
        feed = target;
    }

    static void reset() {
        groupMesh = null;
        groupVertexBytes = 0;
        groupVertices = 0;
        groupProbeLen = 0;
        FRAME_SLOTS.clear();
        SCREEN_SLOTS.clear();
        HUD_SLOTS.clear();
        slots = FRAME_SLOTS;
        screenRecording = false;
        screenRetained = false;
        hudRecording = false;
        hudRetained = false;
        CALL_CACHE.clear();
        // After a reset or recovery Rust may lack definitions: redefine on next use.
        STATE_IDS.clear();
        nextStateId = 0;
        active = false;
        suppress = null;
        scope = null;
        GuiQuadCapture.reset();
        com.rustvulkan.gl.GlStream.setElide(false);
        imActive = false;
        imCount = 0;
        loadingScope = false;
        fboFb = null;
        fboLane = 0;
        clearParticleRun();
    }

    /** The render-pipeline stretches Rust reproduces. Each masks the vanilla
     * framebuffer for its {@link VanillaOff} token; the flags say what else the
     * stretch needs. */
    public enum Scope {
        /** {@code renderEntities}: entity draws capture through EntityCapture, so
         * this only masks. */
        ENTITIES("entities", false, false, false),
        /** Dig-crack overlay before the entity pass; the GUI vertex carries its
         * per-vertex lightmap (uv1), the entity vertex has no slot for it. */
        CRACK("crack", true, true, false),
        /** Lit and normal particles, with their own texture state and uv1. */
        PARTICLES("particles", true, true, false),
        /** Native rain/snow (tag 44): only masks the vanilla draw. */
        WEATHER("weather", false, false, false),
        /** World-pass immediate draws outside the entity scope: the GUI path
         * carries their full per-draw state and projection verbatim. */
        WEATHER_FALLBACK("weather", true, true, true),
        SELECTION("selection", true, true, true),
        WORLD_LAST("worldlast", true, true, true),
        BORDER("border", true, true, true),
        /** Provider-installed sky/cloud renderers and non-surface skies (the End):
         * arbitrary code over the world-immediate lane — the captured depth
         * state keeps sky geometry behind terrain. The vanilla surface sky and
         * clouds are native instead ({@code vanillaOff} cancels the method). */
        SKY("sky", true, true, true),
        CLOUDS("clouds", true, true, true),
        /** Hands vanilla keeps (maps, TEISR, glint, custom renderers): their own
         * projection rides TAG_GUI_DRAW; the depth clear before renderHand is
         * replayed so they draw over the world. */
        HAND("hand", false, true, false);

        final String token;
        final boolean ensureFrame;
        final boolean capture;
        final boolean worldImmediate;

        Scope(String token, boolean ensureFrame, boolean capture, boolean worldImmediate) {
            this.token = token;
            this.ensureFrame = ensureFrame;
            this.capture = capture;
            this.worldImmediate = worldImmediate;
        }
    }

    /** The open {@link Scope}, or null. Scopes don't nest. */
    private static Scope scope;

    private static final boolean WIRE = Boolean.getBoolean("rustvulkan.feed");

    /** Whether draws the Java renderer already took are still also sent to
     * the Rust renderer. */
    static boolean wire() {
        return WIRE || !JavaGpuProbe.active();
    }

    /** The open scope's token, for diagnostics. */
    static String scopeName() {
        return scope == null ? "none" : scope.token;
    }

    /** A world-immediate scope is open: world-space VBO/list draws there emit
     * entity call records. */
    static boolean worldImmediate() {
        return scope != null && scope.worldImmediate;
    }

    public static void open(Scope next) {
        flushGroup();
        scope = next;
        if (next.ensureFrame) {
            EntityCapture.ensureFrameOpen();
        }
        if (next.capture) {
            active = feed != null && EntityCapture.frameOpen();
            if (!active) {
                if (screenRecording || hudRecording) {
                    rvActiveDropLog("scope open " + next.token);
                }
                return;
            }
        }
        if (next == Scope.HAND) {
            onClear(GL11.GL_DEPTH_BUFFER_BIT);
        }
        suppressStart(next.token);
    }

    public static void close() {
        Scope open = scope;
        if (open == null) {
            return;
        }
        scope = null;
        if (open == Scope.HAND) {
            FirstPersonCapture.handClosed();
        }
        clearParticleRun();
        flushGroup();
        suppressEnd();
        if (open.capture) {
            if (screenRecording || hudRecording) {
                rvActiveDropLog("scope close " + open.token);
            }
            active = false;
        }
    }

    /** Head of {@code setupOverlayRendering} inside updateCameraAndRender (both branches).
     * {@code draws} keeps counting monotonically: the first-person hand scope earlier in
     * the frame already consumed slots, and resetting here would alias their mesh handles. */
    public static void begin() {
        flushGroup();
        // Menus and other no-world draws never reach the entity pass, so the
        // frame may not exist yet — the synthetic default-camera frame covers that.
        EntityCapture.ensureFrameOpen();
        active = feed != null && EntityCapture.frameOpen();
        suppressStart("hud");
        long now = System.currentTimeMillis();
        if (STATS && now >= nextStats) {
            nextStats = now + 2000;
            RustVulkanMod.LOGGER.info("gui emit: {} probe hits, {} misses, {} mesh uploads",
                    probeHits, probeMisses, meshUploads);
            probeHits = probeMisses = meshUploads = 0;
        }
    }

    /** Whether another mod's mixin applies to {@code GuiMainMenu} (null until checked). */
    private static Boolean panoramaPatched;

    /**
     * Head of {@code GuiMainMenu.renderSkybox}: emits the native panorama record
     * and returns true so the caller cancels the vanilla skybox. That is eight GL
     * passes, a texture copy and the per-frame texture readback the generic path
     * needed.
     *
     * <p>{@code renderSkybox} is private, so whenever it runs it is vanilla's
     * algorithm: subclasses of the menu stay native. Swapped face images stay
     * native too (Rust loads whatever paths the array holds, through the asset
     * roots, so resource packs and mod assets apply). Only a foreign mixin on the
     * menu class can change the algorithm itself; that case keeps the generic path.
     */
    public static boolean panorama(Object screen, float timer, int width, int height,
            net.minecraft.util.ResourceLocation[] faces) {
        if (!active || feed == null || foreign() || offscreen() || !VanillaOff.enabled("panorama")
                || faces.length != 6 || panoramaPatched()) {
            return false;
        }
        byte[][] paths = new byte[6][];
        long size = 908 + 12 + 4;
        for (int i = 0; i < 6; i++) {
            paths[i] = String.valueOf(faces[i]).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            size += 4 + paths[i].length;
        }
        flushGroup();
        RustVulkanMod.ensureAssetRoots();
        writeDrawRecord(FeedBuffer.TAG_GUI_PANORAMA, 0, size);
        feed.putInt(Float.floatToRawIntBits(timer)).putInt(Float.floatToRawIntBits(width))
                .putInt(Float.floatToRawIntBits(height)).putInt(6);
        for (byte[] path : paths) {
            feed.putString(path);
        }
        return true;
    }

    /** Conservative: any other mod's mixin on the menu class may touch the
     * panorama methods, so the native path steps aside (logged once). */
    /** Whether another mod's mixin is applied to the menu class (the Java
     * panorama steps aside under the same rule as the Rust one). */
    static boolean panoramaForeign() {
        return panoramaPatched();
    }

    private static boolean panoramaPatched() {
        if (panoramaPatched == null) {
            java.util.List<String> foreign = new java.util.ArrayList<>();
            try {
                for (org.spongepowered.asm.mixin.extensibility.IMixinInfo mixin
                        : org.spongepowered.asm.mixin.transformer.ClassInfo
                                .forName("net.minecraft.client.gui.GuiMainMenu").getAppliedMixins()) {
                    if (!mixin.getClassName().startsWith("com.rustvulkan.")) {
                        foreign.add(mixin.getClassName());
                    }
                }
            } catch (Throwable t) {
                RustVulkanMod.LOGGER.warn("Could not list GuiMainMenu mixins; assuming none", t);
            }
            panoramaPatched = !foreign.isEmpty();
            if (panoramaPatched) {
                RustVulkanMod.LOGGER.info("Main-menu panorama stays on the GL path: GuiMainMenu is patched by {}",
                        foreign);
            }
        }
        return panoramaPatched;
    }

    /** Head/return of {@code LoadingScreenRenderer.func_73718_a}: the world-load
     * progress screen draws and swaps inside {@code loadWorld}'s blocking loop,
     * so it never reaches {@code updateCameraAndRender} — no render tick arms a
     * frame and {@link #begin} never runs, dropping every Tessellator quad (the
     * dirt background). Bracket the method with the same synthetic no-world
     * frame the normal GUI scope uses. */
    private static boolean loadingScope;

    public static void loadingFrame() {
        // The wait loop is otherwise dead time for the section stream.
        RustVulkanMod.pumpWorldFeed();
        if (foreign()) {
            return;
        }
        if (EntityCapture.frameOpen()) {
            // Inside an already-open frame: arm the GUI scope for the draws, but
            // leave the frame's lifecycle to its owner.
            begin();
            loadingScope = false;
            return;
        }
        EntityCapture.arm();
        begin();
        loadingScope = active;
    }

    public static void loadingFrameEnd() {
        if (!loadingScope || foreign()) {
            return;
        }
        loadingScope = false;
        EntityCapture.endFrame();
        suppressEnd();
    }

    /** Masks the vanilla framebuffer while {@code token} is live-enabled; draws
     * still run and are captured. The state record keeps the unsuppressed state
     * ({@link #suppressing}) so Rust renders what the unmasked draw would show. */
    private static void suppressStart(String token) {
        // Default-on tokens still require a live feed + open frame: masking a
        // draw Rust never receives would hide it from both views. Explicit
        // file/property tokens bypass that check for debugging.
        if (VanillaOff.enabled(token)
                && (VanillaOff.explicit(token) || feed != null && EntityCapture.frameOpen())) {
            suppress = token;
            syncElide();
            // GL-less: no physical framebuffer exists to mask, and the stub is the
            // logical state tracker — masking it would corrupt the captured state.
            if (!offscreen() && !com.rustvulkan.GlStub.on) {
                GL11.glColorMask(false, false, false, false);
                GL11.glDepthMask(false);
            }
        }
    }

    /** Mirrors {@link #dropping()} into {@link com.rustvulkan.gl.GlStream} so
     * draw-only state calls also skip the driver while the scope can't be seen. */
    static void syncElide() {
        com.rustvulkan.gl.GlStream.setElide(dropping());
    }

    /** Either path is compiling a display list (raw GL11 or GlStateManager). */
    private static boolean listCompiling() {
        return compilingList != 0 || EntityCapture.compiling();
    }

    private static void suppressEnd() {
        if (suppress != null) {
            suppress = null;
            syncElide();
            // Restore the mirror's logical masks, not unconditional true — a
            // scope entered while writes were legitimately off would otherwise
            // leave real GL diverged and the frame-end verify flags the drift.
            // GL-less: the stub's masks were never touched, so nothing restores.
            if (!com.rustvulkan.GlStub.on) {
                int flags = com.rustvulkan.gl.GlState.state()[0];
                GL11.glColorMask((flags & 1 << 9) == 0, (flags & 1 << 10) == 0,
                        (flags & 1 << 11) == 0, (flags & 1 << 12) == 0);
                GL11.glDepthMask((flags & 4) != 0);
            }
        }
    }

    /** True while a suppressed scope runs: EntityDrawState overrides the masked
     * write-off bits so the captured record keeps the unsuppressed state. */
    static boolean suppressing() {
        return suppress != null;
    }

    /** True while a suppressed scope runs and calls would really submit —
     * outside list-compile, where they buffer into the list instead. Real
     * draw submission points check this and skip the call: the scope's
     * framebuffer is masked anyway, so a skipped draw is visually identical
     * and purely cheaper. Compile-mode calls must still buffer. */
    public static boolean dropping() {
        return suppress != null && !listCompiling() && !offscreen();
    }

    /** Head of {@code GlStateManager.callList} while the GUI scope is active
     * (first-person arm + held-map model lists): emit the draw against the
     * already-defined retained mesh. Returns true when the scope consumed it. */
    public static boolean onCallList(int list) {
        gsmListCalls++;
        long start = CaptureTimer.start();
        try {
            return onCallListImpl(list);
        } finally {
            CaptureTimer.gui(start);
        }
    }

    private static boolean onCallListImpl(int list) {
        if (foreign()) {
            return false;
        }
        flushGroup();
        if (!active && fboLane == 0 || feed == null) {
            return false;
        }
        int wire = EntityCapture.ensureListSent(list);
        if (wire < 0) {
            gsmListNoWire++;
        }
        if (wire >= 0) {
            gsmListWire++;
            DrawCache cache = CALL_CACHE.computeIfAbsent(wire, k -> new DrawCache());
            GlStream.replayList(list);
            javaMeshFloorList(list);
            probe();
            if (cache.record && probeEquals(cache.probe, cache.probeLen)) {
                retryDeferredTextures();
                feed.begin(FeedBuffer.TAG_GUI_DRAW_SAME, 8).putInt(wire);
            } else {
                writeDraw(wire);
                cache.record = true;
                probeStore(cache);
            }
        }
        return true;
    }

    /** A retained native mesh drawn under the current GL state: GUI items draw
     * their registered flat-model meshes instead of rebuilding quads each frame.
     * Same record and replay cache as a captured call list. */
    static boolean meshDraw(int mesh) {
        if (foreign() || !active && fboLane == 0 || feed == null) {
            return false;
        }
        flushGroup();
        DrawCache cache = CALL_CACHE.computeIfAbsent(mesh, k -> new DrawCache());
        probe();
        if (cache.record && probeEquals(cache.probe, cache.probeLen)) {
            retryDeferredTextures();
            feed.begin(FeedBuffer.TAG_GUI_DRAW_SAME, 8).putInt(mesh);
        } else {
            writeDraw(mesh);
            cache.record = true;
            probeStore(cache);
        }
        return true;
    }

    /** Whether a Tessellator draw right now reaches {@link #emit} — the gate
     * {@link #onDraw} applies. */
    static boolean tessellatorCaptured() {
        return !foreign() && feed != null && (active && !offscreen() || fboLane != 0)
                && !(fboBlit > 0 && fboBlitMain);
    }

    /** Whether {@link #meshDraw} would emit right now. */
    static boolean meshDrawReady() {
        return !foreign() && (active || fboLane != 0) && feed != null;
    }

    /** Last emitted state record per call-list wire handle (items/arm overlays). */
    private static final java.util.HashMap<Integer, DrawCache> CALL_CACHE = new java.util.HashMap<>();

    /** Render-tick END: retires draw slots unused this frame, before TAG_FRAME_END.
     * The "hud" scope opened at {@link #begin} spans the whole overlay phase —
     * this is where it closes. */
    static void endFrame() {
        clearParticleRun();
        suppressEnd();
        if (screenRecording) {
            // drawScreen threw before its RETURN: nothing is retained.
            screenEnd();
            screenRetained = false;
        }
        if (hudRecording) {
            hudEnd();
            hudRetained = false;
        }
        flushGroup();
        FRAME_SLOTS.finish(feed);
        active = false;
        rvFramesSeen++;
        if (rvSuppressedDraws > 0 && System.nanoTime() >= rvSuppressedWarnAt) {
            rvSuppressedWarnAt = System.nanoTime() + 2_000_000_000L;
            com.rustvulkan.RustVulkanMod.LOGGER.warn(
                    "gui: {} draws not emitted (inactive={} offscreen={} blitMain={}, fboOffscreen={} vpOffscreen={} fboFb={})",
                    rvSuppressedDraws, rvSuppInactive, rvSuppOffscreen, rvSuppBlitMain,
                    fboOffscreen, vpOffscreen,
                    fboFb == null ? "null" : fboFb.framebufferWidth + "x" + fboFb.framebufferHeight);
        }
        rvSuppressedDraws = 0;
        rvSuppInactive = rvSuppOffscreen = rvSuppBlitMain = 0;
    }

    // -- Retained screen -----------------------------------------------------

    /** Screen redraws per second while a GuiScreen is open; the frames between
     * replay the commands Rust kept. Default: the display's refresh rate —
     * redrawing faster can't be seen. {@code -Drustvulkan.guiHz=0} redraws
     * every frame. */
    private static long screenIntervalNanos = -1;
    private static boolean screenRecording;
    /** The last recorded segment held only retainable records. */
    private static boolean screenRetained;
    private static boolean screenRetainable;
    private static Object retainedScreen;
    private static long screenDrawnAt;
    private static int screenWidth, screenHeight;
    private static java.util.Set<Integer> screenTextures = new java.util.HashSet<>();

    private static long screenInterval() {
        String configured = System.getProperty("rustvulkan.guiHz");
        if (configured != null) {
            try {
                int hz = Integer.parseInt(configured.trim());
                return hz <= 0 ? 0 : 1_000_000_000L / Math.min(hz, 1000);
            } catch (NumberFormatException invalid) {
                RustVulkanMod.LOGGER.warn("Ignoring rustvulkan.guiHz={}", configured);
            }
        }
        return 1_000_000_000L / Math.min(Math.max(displayHz(), 60), 1000);
    }

    /** The fastest connected display's refresh rate (0 when unknown): the
     * window may sit on any of them, and redrawing faster than needed only
     * costs time, while redrawing slower would show. */
    private static int refreshCached;
    private static long refreshCachedAt;

    /** The fastest connected display's refresh rate, re-read every few
     * seconds (a monitor can be plugged in or switched); 60 when unknown. */
    public static int displayRefresh() {
        long now = System.nanoTime();
        if (refreshCached == 0 || now - refreshCachedAt > 5_000_000_000L) {
            int hz = displayHz();
            refreshCached = hz > 0 ? hz : 60;
            refreshCachedAt = now;
        }
        return refreshCached;
    }

    private static int displayHz() {
        int hz = 0;
        try {
            for (java.awt.GraphicsDevice device
                    : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                hz = Math.max(hz, device.getDisplayMode().getRefreshRate());
            }
        } catch (Throwable headless) {
            // No AWT display access: fall through to LWJGL's desktop mode.
        }
        try {
            hz = Math.max(hz, org.lwjgl.opengl.Display.getDesktopDisplayMode().getFrequency());
        } catch (Throwable unavailable) {
            // Keep what AWT reported.
        }
        return hz;
    }

    /** Records a retained segment may hold: GUI commands and the retained
     * resources they reference. Anything else (FBO lanes, the panorama, world
     * or entity records) carries per-frame meaning a replay would lose. */
    private static boolean retainable(int tag) {
        return switch (tag) {
            case FeedBuffer.TAG_GUI_DRAW, FeedBuffer.TAG_GUI_DRAW_SAME, FeedBuffer.TAG_GUI_CLEAR,
                    FeedBuffer.TAG_GUI_TEXT, FeedBuffer.TAG_FONT_METRICS, FeedBuffer.TAG_GUI_RECTS,
                    FeedBuffer.TAG_GUI_STATE_DEF, FeedBuffer.TAG_GUI_REF, FeedBuffer.TAG_GUI_SEGMENT,
                    FeedBuffer.TAG_GL_LIST, FeedBuffer.TAG_GL_LIST_RESET, FeedBuffer.TAG_ENTITY_TEXTURE,
                    FeedBuffer.TAG_ENTITY_TEXTURE_DATA, FeedBuffer.TAG_ENTITY_TEXTURE_DELETE,
                    FeedBuffer.TAG_ENTITY_TEXTURE_REGION, FeedBuffer.TAG_RESOURCE_TEXTURE,
                    FeedBuffer.TAG_ATLAS_LAYOUT -> true;
            default -> false;
        };
    }

    // Change-driven redraws: a redraw is due on an event (client tick, mouse
    // move or button change) or while the screen animates on its own. Whether
    // it does is measured: a redraw with no event since the previous one must
    // write the same bytes — if it doesn't, something in the screen moves by
    // the clock, and it keeps the full refresh rate until two redraws match.
    private static int clientTicks;
    private static int drawnTick;
    private static int drawnMouseX, drawnMouseY, drawnButtons;
    private static boolean drawEvent;
    /** The last eventless redraw matched the one before it. */
    private static boolean screenStill;
    /** {@link #screenStill} is re-measured after this time. */
    private static long stillUntil;
    private static boolean probePending;
    private static long screenDigest;
    private static long[] screenDigestTags = new long[0];
    /** Record kinds that differed in the last eventless redraw that didn't match. */
    private static String screenMoving = "";
    private static final long STILL_NANOS = 500_000_000L;

    private static int screenRedraws;

    static int takeScreenRedraws() {
        int count = screenRedraws;
        screenRedraws = 0;
        return count;
    }

    static String screenState() {
        return !screenRetained ? "not retained" : screenStill ? "still" : "animating: " + screenMoving;
    }

    /** Client tick END: input, container updates and tick animations land here. */
    static void clientTick() {
        clientTicks++;
    }

    private static int mouseButtons() {
        int down = 0;
        for (int button = 0; button < 3; button++) {
            down |= org.lwjgl.input.Mouse.isButtonDown(button) ? 1 << button : 0;
        }
        return down;
    }

    /** HEAD of Forge's {@code drawScreen} (events + the screen). True when the
     * kept commands were replayed instead — the caller skips the screen's own
     * code for this frame. */
    public static boolean screenBegin(Object screen, int mouseX, int mouseY) {
        screenRecording = false;
        guiScoped = true;
        if (screenIntervalNanos < 0) {
            // First screen: the display exists by now.
            screenIntervalNanos = screenInterval();
            RustVulkanMod.LOGGER.info("Retained screen: redraws capped at {} Hz", screenIntervalNanos == 0
                    ? "every frame (off)" : String.valueOf(Math.round(1e9 / screenIntervalNanos)));
        }
        if (!active || feed == null || foreign() || offscreen() || suppress == null || fboLane != 0
                || screenIntervalNanos == 0) {
            // Not retaining: the screen draws in full this frame.
            screenRetained = false;
            guiRedrew = true;
            return false;
        }
        flushGroup();
        Minecraft mc = Minecraft.getMinecraft();
        long now = System.nanoTime();
        int buttons = mouseButtons();
        boolean event = clientTicks != drawnTick || mouseX != drawnMouseX || mouseY != drawnMouseY
                || buttons != drawnButtons;
        boolean kept = screenRetained && screen == retainedScreen
                && mc.displayWidth == screenWidth && mc.displayHeight == screenHeight
                && JavaText.canKeep(0);
        if (kept && (!frameDue && now - screenDrawnAt < screenIntervalNanos
                || !event && screenStill && !probePending)) {
            feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(2).putInt(0);
            EntityTextures.keep(screenTextures);
            JavaText.replay(0);
            return true;
        }
        if (!kept) {
            screenStill = false;
            probePending = false;
        }
        feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(0).putInt(0);
        feed.digestStart();
        screenRedraws++;
        screenRecording = true;
        JavaText.recordBegin(0);
        guiRedrew = true;
        screenRetainable = true;
        retainedScreen = screen;
        screenDrawnAt = now;
        screenWidth = mc.displayWidth;
        screenHeight = mc.displayHeight;
        drawEvent = event;
        drawnTick = clientTicks;
        drawnMouseX = mouseX;
        drawnMouseY = mouseY;
        drawnButtons = buttons;
        slots = SCREEN_SLOTS;
        return false;
    }

    // -- Retained HUD ---------------------------------------------------------
    // The in-game overlay (vanilla HUD plus every mod's overlay events — e.g. a
    // minimap) was re-captured every game frame, thousands of times a second for
    // a display that shows a few hundred. It now redraws at the same cap as a
    // retained screen and Rust replays the kept segment (id 1) in between. A redraw
    // emitting anything a segment can't hold keeps the old every-frame behaviour.

    private static boolean hudRecording;
    private static boolean hudRetained;
    private static boolean hudRetainable;
    private static long hudDrawnAt;
    private static int hudWidth;
    private static int hudHeight;
    private static java.util.Set<Integer> hudTextures = new java.util.HashSet<>();
    private static final int HUD_SEGMENT = 1;

    /** Before {@code GuiIngame.renderGameOverlay}. True when the kept HUD was
     * replayed instead — the caller skips the overlay for this frame. */
    public static boolean hudBegin() {
        hudRecording = false;
        guiScoped = true;
        if (screenIntervalNanos < 0) {
            screenIntervalNanos = screenInterval();
            RustVulkanMod.LOGGER.info("Retained HUD/screen: redraws capped at {} Hz", screenIntervalNanos == 0
                    ? "every frame (off)" : String.valueOf(Math.round(1e9 / screenIntervalNanos)));
        }
        if (!active || feed == null || foreign() || offscreen() || suppress == null || fboLane != 0
                || screenIntervalNanos == 0 || screenRecording) {
            // Not retaining: the HUD draws in full this frame.
            hudRetained = false;
            guiRedrew = true;
            return false;
        }
        flushGroup();
        Minecraft mc = Minecraft.getMinecraft();
        long now = System.nanoTime();
        if (hudRetained && mc.displayWidth == hudWidth && mc.displayHeight == hudHeight
                && !frameDue && now - hudDrawnAt < screenIntervalNanos && JavaText.canKeep(HUD_SEGMENT)) {
            feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(2).putInt(HUD_SEGMENT);
            EntityTextures.keep(hudTextures);
            JavaText.replay(HUD_SEGMENT);
            return true;
        }
        feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(0).putInt(HUD_SEGMENT);
        hudRecording = true;
        JavaText.recordBegin(HUD_SEGMENT);
        guiRedrew = true;
        hudRetainable = true;
        hudDrawnAt = now;
        hudWidth = mc.displayWidth;
        hudHeight = mc.displayHeight;
        slots = HUD_SLOTS;
        return false;
    }

    /** After {@code GuiIngame.renderGameOverlay}. */
    public static void hudEnd() {
        if (!hudRecording) {
            return;
        }
        flushGroup();
        // Pending glyph/rect runs belong inside the segment.
        interleave(FeedBuffer.TAG_GUI_SEGMENT);
        feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(1).putInt(HUD_SEGMENT);
        hudRecording = false;
        JavaText.recordEnd(hudRetainable);
        slots = FRAME_SLOTS;
        HUD_SLOTS.finish(feed);
        hudTextures = EntityTextures.frameHandles();
        hudRetained = hudRetainable;
    }

    /** RETURN of Forge's {@code drawScreen}. */
    public static void screenEnd() {
        if (!screenRecording) {
            return;
        }
        flushGroup();
        // Pending glyph/rect runs belong inside the segment (and its digest).
        interleave(FeedBuffer.TAG_GUI_SEGMENT);
        long digest = feed.digestEnd();
        long[] digestTags = feed.digestByTag();
        feed.begin(FeedBuffer.TAG_GUI_SEGMENT, 12).putInt(1).putInt(0);
        screenRecording = false;
        JavaText.recordEnd(screenRetainable);
        slots = FRAME_SLOTS;
        SCREEN_SLOTS.finish(feed);
        screenTextures = EntityTextures.frameHandles();
        screenRetained = screenRetainable;
        long now = System.nanoTime();
        if (!drawEvent) {
            // Nothing happened since the previous redraw: any difference is the
            // screen animating by itself.
            screenStill = digest == screenDigest;
            if (!screenStill && digestTags.length == screenDigestTags.length) {
                screenMoving = FeedBuffer.digestDiff(digestTags, screenDigestTags);
            }
            stillUntil = now + STILL_NANOS;
            probePending = false;
        } else if (!screenStill || now >= stillUntil) {
            probePending = true;
        }
        screenDigest = digest;
        screenDigestTags = digestTags;
    }

    /** Depth of {@code Framebuffer.framebufferRender*} scopes. The main
     * framebuffer's end-of-frame blit is dropped — its content is already the
     * feed — but other-source blits (main-menu panorama, map, mod FBOs) emit
     * with a fresh per-frame texture readback ({@link EntityTextures#refreshBound}). */
    private static int fboBlit;
    private static boolean fboBlitMain;

    public static void fboBlit(boolean on, boolean main) {
        fboBlit += on ? 1 : -1;
        if (on) {
            fboBlitMain = main;
        }
    }

    /** Inside a {@code framebufferRender} scope — entity-pass draws skip
     * capture there regardless of source. */
    static boolean fboBlit() {
        return fboBlit > 0;
    }

    /** True while a Framebuffer other than the game's main target is bound:
     * draws aimed there (panorama skybox, blur passes, map/itemframe renders)
     * never reach the surface — emitting them would paint the FBO pass
     * on-screen with its offscreen viewport. The raw backbuffer ({@code null}
     * via unbindFramebuffer) is a surface target. */
    private static boolean fboOffscreen;

    /** The FBO lane: while a non-main {@code Framebuffer} with a colour texture
     * is bound, draws emit between {@code TAG_FBO_BEGIN}/{@code TAG_FBO_END} —
     * Rust replays them into a render target under the attachment's texture
     * handle, so the FBO's pixels never ride a readback. {@code fboLane} is the
     * target's texture handle (0 = closed); {@code fboFb} the bound object —
     * draw records inside the lane report its dims as their framebuffer. */
    private static net.minecraft.client.shader.Framebuffer fboFb;
    private static int fboLane;

    static boolean fboLaneOpen() {
        return fboLane != 0;
    }

    /** GL framebuffer-id → vanilla Framebuffer, for the raw path: a bind through
     * {@code OpenGlHelper} hits {@link #rawFboTarget} too, and the object carries
     * attachment dims the texture registry may not have seen yet. Entries land
     * on bind; {@link #fboDeleted} clears them. */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<
            net.minecraft.client.shader.Framebuffer> FB_BY_ID =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    /** A raw GL fbo deletion drops its registry entry (id may be reused). */
    public static void fboDeleted(int id) {
        FB_BY_ID.remove(id);
    }

    public static void fboTarget(net.minecraft.client.shader.Framebuffer fb) {
        if (foreign()) {
            return;
        }
        if (fb != null && fb.framebufferObject >= 0) {
            FB_BY_ID.put(fb.framebufferObject, fb);
        }
        boolean before = offscreen();
        Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        // The outline FBO keeps its dedicated path: entity replays into it are
        // already captured as outline-flagged calls for the Rust composite.
        fboOffscreen = fb != null && fb != mc.getFramebuffer()
                && (mc.renderGlobal == null || fb != ((com.rustvulkan.mixin.RenderGlobalAccessor) mc.renderGlobal)
                        .rvEntityOutlineFramebuffer());
        if (compilingList == 0) {
            fboLaneUpdate(fboOffscreen ? fb : null);
        }
        if (before != offscreen()) {
            syncMasks();
        }
    }

    /** Opens/closes the lane on FBO bind transitions. Only one lane is live at
     * a time — a second non-main bind closes the first. Textureless or
     * oversized attachments leave the lane shut (the readback path covers them). */
    private static void fboLaneUpdate(net.minecraft.client.shader.Framebuffer fb) {
        int lane = 0;
        if (fb != null && feed != null && EntityCapture.frameOpen() && fb.framebufferTexture > 0) {
            lane = EntityTextures.fboTexture(
                    fb.framebufferTexture, fb.framebufferTextureWidth, fb.framebufferTextureHeight);
        }
        laneSwap(lane, fb, fb != null ? fb.framebufferWidth : 0, fb != null ? fb.framebufferHeight : 0);
    }

    /** Raw-GL FBO binds ({@code GlStream.glBindFramebuffer}): vanilla Framebuffer
     * internals never reach the mirror, so this only sees mod call sites. Same
     * lane machinery — the colour attachment's GL name + dims come from the
     * mirror and the texture registry. */
    public static void rawFboTarget(int glFbo) {
        if (foreign()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.client.shader.Framebuffer main = mc.getFramebuffer();
        int mainGl = main != null ? main.framebufferObject : 0;
        int outlineGl = mc.renderGlobal != null
                ? ((com.rustvulkan.mixin.RenderGlobalAccessor) mc.renderGlobal)
                        .rvEntityOutlineFramebuffer().framebufferObject
                : 0;
        boolean off = glFbo != 0 && glFbo != mainGl && glFbo != outlineGl;
        boolean before = offscreen();
        fboOffscreen = off;
        if (compilingList == 0) {
            rawFboLaneUpdate(off ? glFbo : 0);
        }
        if (before != offscreen()) {
            syncMasks();
        }
    }

    private static void rawFboLaneUpdate(int glFbo) {
        int lane = 0, w = 0, h = 0;
        // A known vanilla Framebuffer wins — its fields always have the dims;
        // the GlMirror+registry path covers raw FBOs no object exists for.
        net.minecraft.client.shader.Framebuffer fb = glFbo != 0 ? FB_BY_ID.get(glFbo) : null;
        if (feed != null && EntityCapture.frameOpen()) {
            if (fb != null && fb.framebufferTexture > 0) {
                lane = EntityTextures.fboTexture(
                        fb.framebufferTexture, fb.framebufferTextureWidth,
                        fb.framebufferTextureHeight);
                w = fb.framebufferWidth;
                h = fb.framebufferHeight;
            } else if (fb == null) {
                int tex = com.rustvulkan.gl.GlObjects.fboColor.getOrDefault(glFbo, 0);
                if (tex > 0) {
                    EntityTextures.Size s = EntityTextures.textureSize(tex);
                    if (s != null) {
                        lane = EntityTextures.fboTexture(tex, s.width(), s.height());
                        w = s.width();
                        h = s.height();
                    }
                }
            }
        }
        laneSwap(lane, fb, w, h);
    }

    /** Dims a live raw-FBO lane reports on its draw records ({@code fboFb} is
     * null for those). */
    private static int fboW, fboH;

    private static void laneSwap(int lane, net.minecraft.client.shader.Framebuffer fb, int w, int h) {
        if (lane != fboLane) {
            flushGroup();
            if (fboLane != 0) {
                feed.begin(FeedBuffer.TAG_FBO_END, 4);
            }
            if (lane != 0) {
                feed.begin(FeedBuffer.TAG_FBO_BEGIN, 8).putInt(lane);
            }
            fboLane = lane;
            fboFb = fb;
            fboW = w;
            fboH = h;
        }
    }

    /** Real framebuffer masks follow the offscreen state: masked while a
     * suppressed scope targets the surface, restored to the mirror's logical
     * masks while it targets an offscreen region/FBO (whose pixels get read
     * back or sampled later, so the writes must really land). */
    private static void syncMasks() {
        if (suppress == null || com.rustvulkan.GlStub.on) {
            return;
        }
        syncElide();
        if (offscreen()) {
            int flags = com.rustvulkan.gl.GlState.state()[0];
            GL11.glColorMask((flags & 1 << 9) == 0, (flags & 1 << 10) == 0,
                    (flags & 1 << 11) == 0, (flags & 1 << 12) == 0);
            GL11.glDepthMask((flags & 4) != 0);
        } else {
            GL11.glColorMask(false, false, false, false);
            GL11.glDepthMask(false);
        }
    }

    /** Offscreen marker from the last {@code glViewport}: a viewport other
     * than the display size means the draws aim at an offscreen surface
     * region — the menu panorama renders its skybox into a 256² backbuffer
     * corner and feeds it back via {@code glCopyTexSubImage2D}; foreign FBO
     * binds set their own viewports the same way. */
    private static boolean vpOffscreen;

    /** Called from {@code GlStream.glViewport} — every viewport change runs
     * through it. While a suppression scope is live, offscreen writes must
     * still really land (GPU feedback reads them), so the logical masks are
     * restored offscreen and re-masked when the surface viewport returns. */
    public static void viewport(int x, int y, int w, int h) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || foreign()) {
            return;
        }
        boolean off = x != 0 || y != 0 || w != mc.displayWidth || h != mc.displayHeight;
        if (off != vpOffscreen) {
            boolean before = offscreen();
            vpOffscreen = off;
            if (before != offscreen()) {
                syncMasks();
            }
        }
    }

    /** Either offscreen marker — feed draws/clears skip while either holds. */
    static boolean offscreen() {
        return fboOffscreen || vpOffscreen;
    }

    /** Probe: active-scope draws suppressed by an offscreen marker this frame
     * (reported at {@link #endFrame}). A frame-scale count is the GUI-collapse
     * signature; legit FBO-lane draws don't reach this branch. */
    private static int rvSuppressedDraws;
    private static int rvSuppInactive, rvSuppOffscreen, rvSuppBlitMain;
    private static long rvSuppressedWarnAt;
    private static int rvActiveDropLogs;

    /** Probe: something turned `active` off while a retained segment record was
     * open — every draw after it bails silently, so the segment (and often the
     * frame) commits short. Bounded; names the transition site. */
    private static void rvActiveDropLog(String site) {
        if (rvActiveDropLogs++ < 20) {
            com.rustvulkan.RustVulkanMod.LOGGER.warn(
                    "gui: active dropped mid-record by {} (screen={} hud={} recording={})",
                    site, screenRecording, hudRecording, EntityCapture.frameOpen());
        }
    }

    private static final java.util.Set<String> INACTIVE_SEEN = new java.util.HashSet<>();
    private static int rvFramesSeen;

    /** Who draws through the Tessellator while no capture scope is open: the
     * first six distinct call sites, once each (bounded diagnostic). */
    private static void rvInactiveProbe() {
        // Steady state only: the first frames after a join are not armed yet.
        if (INACTIVE_SEEN.size() >= 6 || rvFramesSeen < 2000) {
            return;
        }
        StringBuilder site = new StringBuilder();
        StackTraceElement[] stack = new Throwable().getStackTrace();
        int shown = 0;
        for (int i = 3; i < stack.length && shown < 7; i++) {
            String name = stack[i].getClassName();
            if (name.startsWith("com.rustvulkan.") || name.startsWith("org.spongepowered.")) {
                continue;
            }
            site.append(shown == 0 ? "" : " <- ").append(name.substring(name.lastIndexOf('.') + 1)).append('.')
                    .append(stack[i].getMethodName());
            shown++;
        }
        site.append(" [scope=").append(scopeName()).append(" frameOpen=").append(EntityCapture.frameOpen())
                .append(" inEntityPass=").append(EntityCapture.inEntityPass()).append(']');
        if (INACTIVE_SEEN.add(site.toString())) {
            com.rustvulkan.RustVulkanMod.LOGGER.info("gui: draw outside any capture scope: {}", site);
        }
    }

    /** Head of {@code Tessellator.draw}: captures immediate GUI geometry + state. */
    public static void onDraw(BufferBuilder buffer) {
        if (feed != null && (active && !offscreen() || fboLane != 0)) {
            if (fboBlit > 0) {
                if (fboBlitMain) {
                    rvSuppBlitMain++;
                    return;
                }
                EntityTextures.refreshBound();
            }
            emit(buffer);
        } else if (feed != null) {
            // Not suppressed, just not this path's: entity-pass draws are
            // taken by EntityCapture (FastTESR batches, model list compiles),
            // and framebuffer blits copy targets the renderer does not use.
            if (EntityCapture.inEntityPass() || EntityCapture.compilingList() || fboBlit > 0) {
                return;
            }
            rvSuppressedDraws++;
            if (!active) {
                rvSuppInactive++;
                rvInactiveProbe();
            }
            if (active && offscreen() && fboLane == 0) {
                rvSuppOffscreen++;
            }
        }
    }

    /** Ordered emission shared by Tessellator and immediate-mode captures.
     * Consecutive draws with identical format and probed state are coalesced into
     * a single mesh + draw record (GuiSlot-heavy screens emit ~180 records
     * otherwise): the pending group accumulates vertex bytes until the next
     * emit's probe differs, then flushes through the normal slot path. Merging
     * only applies to modes where vertex concatenation is safe (triangles/quads —
     * strips would corrupt the index stream).
     *
     * Two sources: {@link #emit(BufferBuilder)} writes vertex bytes straight into
     * the group accumulator (one copy total); the immediate-mode path already
     * materialized its vertices in {@link EntityCapture#SNAP}, so {@link #emit()}
     * copies from the scratch. Both read the snap* header fields. */
    private static void emit(BufferBuilder buffer) {
        long start = CaptureTimer.start();
        try {
            emitImpl(buffer);
        } finally {
            CaptureTimer.gui(start);
        }
    }

    private static void emitImpl(BufferBuilder buffer) {
        if (foreign()) {
            return;
        }
        probe();
        // Claimed item quads skipped vanilla's vertex write: they go out first
        // (or are written back into the buffer when they can't go native).
        GuiQuadCapture.draw(buffer);
        if (particleCount > 0 && buffer.getVertexCount() == 0) {
            // Every particle in the batch was virtual: nothing was built to capture.
            int n = particleCount;
            boolean virtualOnly = particleVirtual == n;
            clearParticleRun();
            if (virtualOnly) {
                emitParticles(n);
            }
            return;
        }
        if (!EntityCapture.snapshotHead(buffer)) {
            return;
        }
        javaMeshFloor(buffer);
        if (blitRects(buffer)) {
            return;
        }
        if (particleCount > 0) {
            // Claimed base renderParticle calls (same basis) go semantic; quads
            // from particles that render themselves — overrides that skip the
            // base — keep the captured path, so one custom particle no longer
            // drops the whole layer to capture.
            int n = particleCount;
            // Virtual claims can't fall back to capture (no vertices exist): such a
            // run always goes semantic.
            boolean basis = particleVirtual > 0 || !particleBad && EntityCapture.snapMode == 7;
            boolean all = basis && EntityCapture.snapVertices == (n - particleVirtual) * 4;
            BufferBuilder rest = basis && !all ? unclaimedParticles(buffer, n) : null;
            clearParticleRun();
            if (all) {
                emitParticles(n);
                return;
            }
            if (rest != null) {
                emitParticles(n);
                try {
                    if (EntityCapture.snapshotHead(rest)) {
                        captureGroup(rest);
                    }
                } finally {
                    rest.finishDrawing();
                }
                return;
            }
        }
        captureGroup(buffer);
    }

    /** Java-owned residual floor: whatever the semantic funnels didn't claim
     * goes out as canonical mesh instances — generic blits, particle geometry,
     * custom mod tessellator content. Hooked before the claim checks because
     * the Java path has no particle/blit semantics of its own yet: the mesh
     * representation is visually identical (same fixed-function math), and
     * claimed item quads never reach here since they skip the vertex write.
     * Runs once per buffer — the particle partial path re-snapshots into the
     * same fields only after this already emitted. */
    private static void javaMeshFloor(BufferBuilder buffer) {
        javaMeshFloorEmit(buffer.getByteBuffer().duplicate(), EntityCapture.snapVertices,
                EntityCapture.snapStride, EntityCapture.SNAP_ELEMENTS, EntityCapture.snapElementCount,
                EntityCapture.snapMode);
    }

    /** Immediate-mode/list-replay twin of the tessellator floor hook: the
     * vertices are already materialized in {@link EntityCapture#SNAP} with the
     * snap* header fields set — same canonical conversion from there. Covers
     * raw glBegin/glEnd geometry and display-list replay, which never pass
     * through a BufferBuilder (the minimap widget is exactly such content). */
    private static void javaMeshFloorIm() {
        imFloorCalls++;
        if (!JavaText.active() || EntityCapture.snapVertices <= 0) {
            return;
        }
        javaMeshFloorEmit(java.nio.ByteBuffer.wrap(EntityCapture.SNAP), EntityCapture.snapVertices,
                EntityCapture.snapStride, EntityCapture.SNAP_ELEMENTS, EntityCapture.snapElementCount,
                EntityCapture.snapMode);
    }

    /** Display-list floor emission: the compiled geometry lives in
     * {@code EntityCapture}'s list table as {@code CapturedDraw} records in the
     * same element-table format the mesh conversion already reads — one mesh
     * draw per recorded draw, under the call-time GL state (post-replay, so
     * intra-list matrix ops are already composed into the matrices). */
    private static void javaMeshFloorList(int list) {
        if (!JavaText.active()) {
            return;
        }
        java.util.List<EntityCapture.CapturedDraw> geometry = EntityCapture.listGeometry(list);
        if (geometry == null) {
            return;
        }
        for (EntityCapture.CapturedDraw draw : geometry) {
            listFloorDraws++;
            javaMeshFloorEmit(java.nio.ByteBuffer.wrap(draw.bytes()), draw.vertices(), draw.stride(),
                    draw.elements(), draw.elements().length, draw.mode());
        }
    }

    /** Bounded diagnostic counters for the display-list/minimap question:
     * which list mechanism fires and why floor draws skip. Removed once the
     * minimap renders. */
    public static int imFloorCalls, imFloorSkipInactive, imFloorSkipDrop, imFloorEmits,
            rawListCalls, gsmListCalls, gsmListNoWire, gsmListWire, listFloorDraws;

    /** One-line digest for the probe's periodic summary. */
    public static String imFloorDigest() {
        return "imfl=" + imFloorCalls + "/" + imFloorEmits + " skipInact=" + imFloorSkipInactive
                + " skipDrop=" + imFloorSkipDrop + " rawList=" + rawListCalls + " gsmList=" + gsmListCalls
                + " wire=" + gsmListWire + "/" + gsmListNoWire + " listDraws=" + listFloorDraws;
    }

    /** Shared floor emission: canonicalizes the described vertex bytes through
     * the mesh pipeline. {@code data} is the tessellator's backing buffer, the
     * SNAP scratch, or a compiled list's retained bytes — the element-table
     * format is identical either way. */
    private static void javaMeshFloorEmit(java.nio.ByteBuffer data, int vertexCount, int stride,
            int[] elements, int elementEntries, int drawMode) {
        // NOT dropping(): suppression masks only the vanilla GL output — the
        // whole point is that the captured draws render through the native
        // pipeline instead ("the state record keeps the unsuppressed state so
        // Rust renders what the unmasked draw would show"). The minimap's tile
        // content is exactly that: suppressed in GL, visible in capture.
        // World geometry drawn after the entity pass belongs to the world pass.
        if (active && fboLane == 0 && (scope == Scope.WORLD_LAST || scope == Scope.BORDER)
                && JavaWorldMesh.worldScope(data, vertexCount, stride, elements, elementEntries, drawMode)) {
            return;
        }
        // A sky or cloud layer the game draws itself (not the surface sky the
        // Java renderer replaces) is world geometry too.
        if (active && fboLane == 0 && (scope == Scope.SKY || scope == Scope.CLOUDS) && JavaGpuProbe.active()
                && JavaWorldMesh.skyScope(data, vertexCount, stride, elements, elementEntries, drawMode,
                        scope == Scope.CLOUDS)) {
            return;
        }
        // Whatever the hand scope tessellates draws with the hand.
        if (active && fboLane == 0 && scope == Scope.HAND
                && JavaWorldMesh.handScope(data, vertexCount, stride, elements, elementEntries, drawMode)) {
            return;
        }
        if (!JavaText.active() || !active || offscreen() || fboLane != 0) {
            if (!active) {
                imFloorSkipInactive++;
            }
            return;
        }
        imFloorEmits++;
        // Fixed-function texturing reads unit 0's binding only while that
        // unit's GL_TEXTURE_2D is enabled; a stale binding under a disabled
        // target draws untextured (JourneyMap's label pills rely on this).
        int texture = com.rustvulkan.gl.GlState.texture2d(0) ? com.rustvulkan.gl.GlState.boundTexture(0) : 0;
        if (texture != 0) {
            com.rustvulkan.javagpu.JavaTextures.captureAtEmission(texture, 0);
        }
        float[] c = imColor;
        int mod = ((int) (c[0] * 255) & 0xff) | (((int) (c[1] * 255) & 0xff) << 8)
                | (((int) (c[2] * 255) & 0xff) << 16) | (((int) (c[3] * 255) & 0xff) << 24);
        // GL scissor is physical pixels, bottom-left origin; wgpu wants
        // top-left — flip with the framebuffer height. Vanilla itself
        // scissors chat and inventory content, so the floor must replicate.
        boolean scissored = com.rustvulkan.gl.GlState.scissorTest();
        int sx = 0, sy = 0, sw = 0, sh = 0;
        if (scissored) {
            int[] box = com.rustvulkan.gl.GlState.scissorBox();
            int fbHeight = net.minecraft.client.Minecraft.getMinecraft().displayHeight;
            sx = box[0];
            sy = Math.max(0, fbHeight - (box[1] + box[3]));
            sw = box[2];
            sh = box[3];
        }
        // The GL viewport rides with the draw, same bottom-left conversion:
        // widgets like the minimap render into a small viewport with a
        // matching ortho — without replication their content fills the
        // surface.
        int[] vp = com.rustvulkan.gl.GlState.viewport();
        int fbH = net.minecraft.client.Minecraft.getMinecraft().displayHeight;
        int vx = vp[0], vw = vp[2], vh = vp[3];
        int vy = Math.max(0, fbH - (vp[1] + vp[3]));
        float[] mvc = com.rustvulkan.gl.GlState.modelview();
        float[] pjc = com.rustvulkan.gl.GlState.projection();
        // Fixed-function depth/alpha state rides with the draw: the minimap's
        // circular clip is a depth mask — a disc writes depth inside the
        // circle, the big tile quads depth-test against it — and the alpha
        // test trims sprite edges. STATE layout: flags [0], depthFunc [1],
        // alphaFunc [8], alphaRef bits [9].
        int[] glState = com.rustvulkan.gl.GlState.state();
        // Fixed-function multitexturing: when unit 1's 2D target is enabled
        // its texture modulates unit 0's output (the lightmap in practice).
        // The texture-matrix-transformed coordinates ride in the vertex data.
        int tex1 = com.rustvulkan.gl.GlState.texture2d(1) ? com.rustvulkan.gl.GlState.boundTexture(1) : 0;
        if (tex1 != 0) {
            com.rustvulkan.javagpu.JavaTextures.captureAtEmission(tex1, 1);
        }
        JavaText.mesh(texture, data, vertexCount, stride,
                elements, elementEntries, drawMode, mod,
                mvc, pjc,
                scissored, sx, sy, sw, sh, vx, vy, vw, vh,
                glState[0], glState[1], glState[8], Float.intBitsToFloat(glState[9]),
                glState[2], glState[3], glState[4], glState[5], tex1);
    }

    /** Generic GUI blits: a POSITION_TEX quad draw whose every quad is an
     * axis-aligned rectangle with UVs varying only along its edges — nine-slice
     * panels, sprites, any mod's hand-rolled blit — goes out as semantic
     * textured rects under the current GL state instead of captured vertices.
     * All-or-nothing: geometry is validated before the first rect is emitted. */
    private static boolean blitRects(BufferBuilder buffer) {
        int vertices = buffer.getVertexCount();
        if (buffer.getVertexFormat() != net.minecraft.client.renderer.vertex.DefaultVertexFormats.POSITION_TEX
                || buffer.getDrawMode() != 7 || vertices == 0 || vertices % 4 != 0 || vertices > 4 * RECT_CAP) {
            return false;
        }
        java.nio.FloatBuffer data = buffer.getByteBuffer().duplicate().order(java.nio.ByteOrder.nativeOrder())
                .position(0).asFloatBuffer();
        int quads = vertices / 4;
        if (BLIT.length < quads * 9) {
            BLIT = new float[quads * 9];
        }
        for (int q = 0; q < quads; q++) {
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
            float z = data.get(q * 20 + 2);
            for (int v = 0; v < 4; v++) {
                int at = (q * 4 + v) * 5;
                float x = data.get(at), y = data.get(at + 1);
                if (data.get(at + 2) != z) {
                    return false;
                }
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
            }
            float u0 = Float.NaN, u1 = Float.NaN, v0 = Float.NaN, v1 = Float.NaN;
            for (int v = 0; v < 4; v++) {
                int at = (q * 4 + v) * 5;
                float x = data.get(at), y = data.get(at + 1), u = data.get(at + 3), w = data.get(at + 4);
                boolean left = x == x0, top = y == y0;
                if (!left && x != x1 || !top && y != y1) {
                    return false;
                }
                if (left) { if (Float.isNaN(u0)) u0 = u; else if (u0 != u) return false; }
                else { if (Float.isNaN(u1)) u1 = u; else if (u1 != u) return false; }
                if (top) { if (Float.isNaN(v0)) v0 = w; else if (v0 != w) return false; }
                else { if (Float.isNaN(v1)) v1 = w; else if (v1 != w) return false; }
            }
            if (Float.isNaN(u0) || Float.isNaN(u1) || Float.isNaN(v0) || Float.isNaN(v1)) {
                return false;
            }
            int at = q * 9;
            BLIT[at] = x0;
            BLIT[at + 1] = y0;
            BLIT[at + 2] = x1;
            BLIT[at + 3] = y1;
            BLIT[at + 4] = z;
            BLIT[at + 5] = u0;
            BLIT[at + 6] = v0;
            BLIT[at + 7] = u1;
            BLIT[at + 8] = v1;
        }
        for (int q = 0; q < quads; q++) {
            int at = q * 9;
            if (!rect(RECT_TEXTURED, BLIT[at], BLIT[at + 1], BLIT[at + 2], BLIT[at + 3], BLIT[at + 4],
                    BLIT[at + 5], BLIT[at + 6], BLIT[at + 7], BLIT[at + 8], 0, 0)) {
                return q > 0;
            }
        }
        return true;
    }

    private static float[] BLIT = new float[9 * 64];

    /** The buffer's quads outside the claimed particles' 4-vertex runs, copied
     * into a scratch builder; null when the claims don't line up with the buffer. */
    private static BufferBuilder unclaimedParticles(BufferBuilder buffer, int n) {
        int total = buffer.getVertexCount();
        net.minecraft.client.renderer.vertex.VertexFormat format = buffer.getVertexFormat();
        int ints = format.getIntegerSize();
        java.nio.IntBuffer source = buffer.getByteBuffer().duplicate().order(java.nio.ByteOrder.nativeOrder())
                .position(0).asIntBuffer();
        int next = 0;
        for (int i = 0; i < n; i++) {
            int start = PARTICLE_STARTS[i];
            if (start < 0) {
                continue; // virtual: no vertices in the buffer
            }
            if (start < next || start + 4 > total) {
                return null;
            }
            next = start + 4;
        }
        if (particleRest == null) {
            particleRest = new BufferBuilder(1 << 16);
        }
        BufferBuilder rest = particleRest;
        rest.begin(7, format);
        next = 0;
        for (int i = 0; i <= n; i++) {
            int end = i < n ? PARTICLE_STARTS[i] : total;
            if (end < 0) {
                continue;
            }
            if (end > next) {
                int[] run = new int[(end - next) * ints];
                source.position(next * ints);
                source.get(run);
                rest.addVertexData(run);
            }
            next = end + 4;
        }
        return rest;
    }

    /** Created on first use — BufferBuilder allocates GL-side memory. */
    private static BufferBuilder particleRest;

    private static void captureGroup(BufferBuilder buffer) {
        if (GuiStats.enabled) {
            GuiStats.draw();
        }
        if (groupMesh != null && mergeable()) {
            appendGroup(buffer);
            return;
        }
        flushGroup();
        startGroup(buffer);
    }

    private static void emit() {
        long start = CaptureTimer.start();
        try {
            emitImpl();
        } finally {
            CaptureTimer.gui(start);
        }
    }

    private static void emitImpl() {
        if (foreign()) {
            return;
        }
        javaMeshFloorIm();
        probe();
        if (GuiStats.enabled) {
            GuiStats.draw();
        }
        if (groupMesh != null && mergeable()) {
            appendGroup();
            return;
        }
        flushGroup();
        startGroup();
    }

    /** The pending group's geometry signature — its draw record was already
     * emitted at {@link #startGroup} (live state, so the record carries the
     * draw's own state). */
    private static int groupMode, groupStride, groupElementCount, groupProbeLen;
    private static int[] groupElements = new int[64];
    private static int[] groupProbe = new int[128];
    private static EntityCapture.DynamicMesh groupMesh;
    private static byte[] groupBytes = new byte[1 << 18];
    private static int groupVertexBytes;
    private static int groupVertices;

    private static boolean mergeable() {
        return (groupMode == 4 || groupMode == 7) && EntityCapture.snapMode == groupMode
                && EntityCapture.snapStride == groupStride
                && groupElementCount == EntityCapture.snapElementCount
                && java.util.Arrays.mismatch(EntityCapture.SNAP_ELEMENTS, 0, EntityCapture.snapElementCount,
                        groupElements, 0, groupElementCount) == -1
                && probeEquals(groupProbe, groupProbeLen);
    }

    /** Shared head of both startGroup variants: takes the slot, emits the record
     * (live state — deferred emission captured the next draw's state and
     * scrambled merged screens), and copies the group's geometry signature. */
    private static void startGroupHead() {
        int slot = slots.draws++;
        while (slots.meshes.size() <= slot) {
            slots.meshes.add(new EntityCapture.DynamicMesh(EntityCapture.reserveMesh()));
        }
        EntityCapture.DynamicMesh mesh = slots.meshes.get(slot);
        while (slots.cache.size() <= slot) {
            slots.cache.add(new DrawCache());
        }
        DrawCache cache = slots.cache.get(slot);
        // The record is geometry-independent (it references the retained handle):
        // probe match alone reuses it — a changed mesh still updates at flushGroup.
        int pdiff = !cache.record ? -2
                : java.util.Arrays.mismatch(PROBE, 0, probeLen, cache.probe, 0, cache.probeLen);
        if (cache.record && pdiff < 0) {
            probeHits++;
            if (GuiStats.enabled) {
                GuiStats.record(false, -1);
            }
            retryDeferredTextures();
            feed.begin(FeedBuffer.TAG_GUI_DRAW_SAME, 8).putInt(mesh.handle);
        } else {
            probeMisses++;
            if (GuiStats.enabled) {
                GuiStats.record(true, pdiff);
            }
            writeDraw(mesh.handle);
            cache.record = true;
            probeStore(cache);
        }
        groupMode = EntityCapture.snapMode;
        groupStride = EntityCapture.snapStride;
        groupElementCount = EntityCapture.snapElementCount;
        if (groupElementCount > groupElements.length) {
            groupElements = new int[groupElementCount];
        }
        System.arraycopy(EntityCapture.SNAP_ELEMENTS, 0, groupElements, 0, groupElementCount);
        System.arraycopy(PROBE, 0, groupProbe, 0, probeLen);
        groupProbeLen = probeLen;
        groupMesh = mesh;
    }

    private static void ensureGroup(int needed) {
        if (needed > groupBytes.length) {
            groupBytes = java.util.Arrays.copyOf(groupBytes, Math.max(groupBytes.length * 2, needed));
        }
    }

    private static void startGroup() {
        startGroupHead();
        ensureGroup(EntityCapture.snapLen);
        System.arraycopy(EntityCapture.SNAP, 0, groupBytes, 0, EntityCapture.snapLen);
        groupVertexBytes = EntityCapture.snapLen;
        groupVertices = EntityCapture.snapVertices;
    }

    private static void startGroup(BufferBuilder buffer) {
        startGroupHead();
        ensureGroup(EntityCapture.snapLen);
        EntityCapture.snapshotBytes(buffer, groupBytes, 0);
        groupVertexBytes = EntityCapture.snapLen;
        groupVertices = EntityCapture.snapVertices;
    }

    private static void appendGroup() {
        ensureGroup(groupVertexBytes + EntityCapture.snapLen);
        System.arraycopy(EntityCapture.SNAP, 0, groupBytes, groupVertexBytes, EntityCapture.snapLen);
        groupVertexBytes += EntityCapture.snapLen;
        groupVertices += EntityCapture.snapVertices;
    }

    private static void appendGroup(BufferBuilder buffer) {
        ensureGroup(groupVertexBytes + EntityCapture.snapLen);
        EntityCapture.snapshotBytes(buffer, groupBytes, groupVertexBytes);
        groupVertexBytes += EntityCapture.snapLen;
        groupVertices += EntityCapture.snapVertices;
    }

    /** Merged draws only grow the pending group's retained mesh — the draw record
     * already points at it, so Rust draws the accumulated vertices at frame end.
     * Compares scratch vs {@code previous} in place; the retained copy allocates
     * only when the geometry actually changed. */
    private static void flushGroup() {
        if (rectCount > 0) {
            flushRects();
        }
        if (groupMesh == null) {
            return;
        }
        if (feed != null) {
            if (!groupMesh.unchanged(groupMode, groupVertices, groupStride,
                    groupElements, groupElementCount, groupBytes, groupVertexBytes)) {
                meshUploads++;
                if (GuiStats.enabled) {
                    GuiStats.mesh(groupVertexBytes);
                    GuiStats.upload(hash(groupMode, groupVertices, groupStride,
                            groupElements, groupElementCount, groupBytes, groupVertexBytes),
                            firstDiff(groupMesh, groupBytes, groupVertexBytes));
                }
                groupMesh.update(feed, new EntityCapture.CapturedDraw(groupMode, groupVertices,
                        groupStride, java.util.Arrays.copyOf(groupElements, groupElementCount),
                        java.util.Arrays.copyOf(groupBytes, groupVertexBytes)));
            }
        }
        groupMesh = null;
        groupProbeLen = 0;
        groupVertexBytes = 0;
        groupVertices = 0;
    }

    /** Content hash over a pending group's signature + bytes, for upload
     * classification ({@link GuiStats#upload}). */
    private static long hash(int mode, int vertices, int stride, int[] elements, int elementCount,
            byte[] bytes, int len) {
        int h = mode;
        h = h * 31 + vertices;
        h = h * 31 + stride;
        h = h * 31 + elementCount;
        for (int i = 0; i < elementCount; i++) {
            h = h * 31 + elements[i];
        }
        for (int i = 0; i < len; i++) {
            h = h * 31 + bytes[i];
        }
        return h & 0xffffffffL;
    }

    /** First byte offset where the group's content differs from the mesh's
     * retained copy: -2 fresh mesh, -1 byte-identical (signature/alias churn). */
    private static int firstDiff(EntityCapture.DynamicMesh mesh, byte[] bytes, int len) {
        EntityCapture.CapturedDraw p = mesh.previous();
        if (p == null) {
            return -2;
        }
        return java.util.Arrays.mismatch(bytes, 0, len, p.bytes(), 0,
                Math.min(len, p.bytes().length));
    }

    /** Periodic "gui emit" telemetry — off unless {@code -Drustvulkan.stats}. */
    private static final boolean STATS = Boolean.getBoolean("rustvulkan.stats");
    private static int probeHits, probeMisses, meshUploads;
    private static long nextStats;

    private static final class DrawCache {
        /** Whether {@link #probe} holds a live record's state. The emitted record
         * itself is not kept: dedup may replace the 908-byte body with a compact
         * STATE_DEF/REF pair, so tail bytes are unreliable — the probe is the
         * identity. */
        boolean record;
        int[] probe;
        int probeLen;
    }

    /** Scratch for {@link #probe} — shared across emits so the hot hit path
     * allocates nothing. */
    private static final int[] PROBE = new int[128];
    private static int probeLen;

    /** Representative GL values for {@link DrawCache}: active unit + both unit
     * bindings, blend/depth/alpha functions, enable bits, scissor, viewport,
     * current colour/normal and both matrices (~20 queries vs ~60 in writeDraw).
     * Fills {@link #PROBE} and returns the used length. */
    private static int probe() {
        int[] values = PROBE;
        int n = 0;
        values[n++] = GL13.GL_TEXTURE0 + GlState.activeUnit();
        values[n++] = GlState.boundTexture(GlState.activeUnit());
        values[n++] = GlState.boundTexture(1);
        int[] st = GlState.state();
        values[n++] = st[2];
        values[n++] = st[3];
        values[n++] = st[1];
        values[n++] = st[8];
        values[n++] = st[9];
        int enables = 0;
        enables |= GlState.scissorTest() ? 1 : 0;
        enables |= (st[0] & 2) != 0 ? 2 : 0;
        enables |= (st[0] & 8) != 0 ? 4 : 0;
        enables |= (st[0] & 32) != 0 ? 8 : 0;
        enables |= (st[0] & 16) != 0 ? 16 : 0;
        enables |= (st[0] & 1) != 0 ? 32 : 0;
        enables |= GlState.texture2d(GlState.activeUnit()) ? 64 : 0;
        enables |= GlState.normalize() ? 128 : 0;
        enables |= GlState.rescaleNormal() ? 256 : 0;
        enables |= GlState.shadeModel() == GL11.GL_FLAT ? 512 : 0;
        enables |= (st[0] & 4) != 0 ? 0 : 1024;
        values[n++] = enables;
        for (int i = 0; i < 4; i++) {
            values[n++] = GlState.scissorBox()[i];
        }
        for (int i = 0; i < 4; i++) {
            values[n++] = GlState.viewport()[i];
        }
        for (int i = 0; i < 4; i++) {
            values[n++] = Float.floatToRawIntBits(imColor[i]);
        }
        float[] curNormal = imNormalValues();
        for (int i = 0; i < 3; i++) {
            values[n++] = Float.floatToRawIntBits(curNormal[i]);
        }
        float[] mv = GlState.modelview();
        for (int i = 0; i < 16; i++) {
            values[n++] = Float.floatToRawIntBits(mv[i]);
        }
        float[] pj = GlState.projection();
        for (int i = 0; i < 16; i++) {
            values[n++] = Float.floatToRawIntBits(pj[i]);
        }
        for (int unit = 0; unit < 3; unit++) {
            // A disabled unit's texture matrix can't affect the draw: one marker word.
            if (!GlState.texture2d(unit)) {
                values[n++] = 0x7FC0FFFF;
                continue;
            }
            float[] tm = GlState.textureMatrix(unit);
            for (int i = 0; i < 16; i++) {
                values[n++] = Float.floatToRawIntBits(tm[i]);
            }
        }
        probeLen = n;
        return n;
    }

    /** True when the cached probe equals the current {@link #PROBE} scratch. */
    private static boolean probeEquals(int[] cached, int cachedLen) {
        return java.util.Arrays.mismatch(PROBE, 0, probeLen, cached, 0, cachedLen) == -1;
    }

    /** Probe-hit draws emit a SAME record without {@code writeDraw}'s texture
     * captures — but a texture deferred by ring congestion still needs its retry,
     * and its handle must stay in {@code FRAME_HANDLES} so it isn't retired.
     * {@code captureUnit}'s fast path is a few lookups for already-sent ids. */
    private static void retryDeferredTextures() {
        for (int unit = 0; unit < 3; unit++) {
            EntityTextures.captureUnit(GL13.GL_TEXTURE0 + unit);
        }
    }

    /** Copies {@link #PROBE} into a pooled slot array, allocating on first use. */
    private static void probeStore(DrawCache cache) {
        if (cache.probe == null) {
            cache.probe = new int[PROBE.length];
        }
        System.arraycopy(PROBE, 0, cache.probe, 0, probeLen);
        cache.probeLen = probeLen;
    }

    /** Head of {@code GlStateManager.glBegin}: starts accumulating an immediate-mode
     * vertex stream when the mode maps to a decoded primitive (triangles, strips,
     * quads — same set {@code decode_gui_list} accepts). */
    public static void imBegin(int mode) {
        if (foreign()) {
            return;
        }
        // No flushGroup here: the pending group's record already emitted at its own
        // start, so an im sequence between it and the next emit keeps ordering.
        // Flushing here would prevent consecutive immediate draws from merging.
        // All decode-supported topologies: points/lines/strips/fans/quads/poly —
        // the entity/gui decoders preserve each mode's own index stream now.
        imActive = (active || EntityCapture.inEntityPass()) && feed != null && mode >= 0 && mode <= 9;
        // glyph() runs at the INVOKE glBegin hook — before this imBegin — so a
        // counter mark can't see it; it claims the quad with a flag instead.
        imGlyphClaim = glyphClaim;
        glyphClaim = false;
        imCount = 0;
        if (!imActive) {
            return;
        }
        imMode = mode;
        // Current attributes (texcoord/colour/normal) are tracked, not queried:
        // every writer in a captured pass is proxied or mixinned, and the compat
        // layer's GL_CURRENT_* queries return stale buffer contents on this stack
        // (matrix rows read back as "colour" — 2/854 = the ortho X-scale).
    }

    public static void imTexCoord(float s, float t) {
        if (!foreign()) {
            imTex[0] = s;
            imTex[1] = t;
        }
    }

    public static void imColor(float red, float green, float blue, float alpha) {
        if (!foreign()) {
            if (rectCount > 0) {
                // Textured rects draw in the current colour: the run keeps the old one.
                flushRects();
            }
            if (glyphCount > 0) {
                // im* fields update ahead of the GL op that changes mirror state —
                // flush the run so its record keeps the colour it was drawn under.
                flushGlyphs();
            }
            imColor[0] = red;
            imColor[1] = green;
            imColor[2] = blue;
            imColor[3] = alpha;
        }
    }

    public static void imNormal(float x, float y, float z) {
        if (!foreign()) {
            if (rectCount > 0) {
                flushRects();
            }
            if (glyphCount > 0) {
                flushGlyphs();
            }
            imNormal[0] = x;
            imNormal[1] = y;
            imNormal[2] = z;
        }
    }

    public static void imVertex(float x, float y, float z) {
        if (!imActive || imCount >= MAX_IM_VERTICES || foreign()) {
            return;
        }
        int at = imCount++ * IM_FLOATS;
        if (at + IM_FLOATS > imVertices.length) {
            imVertices = java.util.Arrays.copyOf(imVertices, imVertices.length * 2);
        }
        imVertices[at] = x;
        imVertices[at + 1] = y;
        imVertices[at + 2] = z;
        imVertices[at + 3] = imTex[0];
        imVertices[at + 4] = imTex[1];
        System.arraycopy(imColor, 0, imVertices, at + 5, 4);
        System.arraycopy(imNormal, 0, imVertices, at + 9, 3);
    }

    /** Fixed element map for the immediate-mode format (pos float3, uv0 float2,
     * colour float4, normal float3 — stride 48). Shared constant: never mutated. */
    private static final int[] IM_ELEMENTS = {
            0, 0, 3, 0,   // position, float3 @0
            3, 0, 2, 12,  // tex coord 0, float2 @12
            2, 0, 4, 20,  // colour, float4 @20
            1, 0, 3, 36,  // normal, float3 @36
    };

    /** Head of {@code GlStateManager.glEnd}: emits the accumulated strip as a GUI draw
     * through the shared scratch — no allocation per draw. */
    public static void imEnd() {
        if (!imActive || foreign()) {
            return;
        }
        imActive = false;
        int count = imCount;
        imCount = 0;
        if (fontDepth > 0 && imGlyphClaim) {
            // Inside renderChar and a semantic glyph record covered this quad.
            return;
        }
        int minVertices = imMode == 0 ? 1 : imMode <= 3 ? 2 : 3;
        if (count < minVertices) {
            return;
        }
        int mode = imMode;
        int vertices = count;
        int len = count * IM_FLOATS * 4;
        if ((mode == 1 || mode == 2 || mode == 3) && imLineWidth > 1.0f) {
            // wgpu lines are always 1px: expand wide lines into quads in clip
            // space so the emitted geometry keeps the real pixel width.
            float[] ex = expandLines(mode, count);
            if (ex != null) {
                mode = 7;
                vertices = ex.length / IM_FLOATS;
                len = vertices * IM_FLOATS * 4;
                ensureSnap(len);
                java.nio.ByteBuffer.wrap(EntityCapture.SNAP)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(ex);
            }
        } else if (mode == 0 && imPointSize > 1.0f) {
            float[] ex = expandPoints(count);
            if (ex != null) {
                mode = 7;
                vertices = ex.length / IM_FLOATS;
                len = vertices * IM_FLOATS * 4;
                ensureSnap(len);
                java.nio.ByteBuffer.wrap(EntityCapture.SNAP)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(ex);
            }
        } else if (mode == 5) {
            // Expand the strip to a triangle list so it can coalesce with adjacent
            // draws — a strip is a single sequence and can't concatenate, while
            // mode-4 soup merges freely. Strip winding alternates: even i emits
            // (i, i+1, i+2), odd i emits (i+1, i, i+2).
            mode = 4;
            vertices = (count - 2) * 3;
            len = vertices * IM_FLOATS * 4;
            ensureSnap(len);
            java.nio.FloatBuffer f = java.nio.ByteBuffer.wrap(EntityCapture.SNAP)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            for (int i = 0; i + 2 < count; i++) {
                int a = (i & 1) == 0 ? i : i + 1;
                int b = (i & 1) == 0 ? i + 1 : i;
                f.put(imVertices, a * IM_FLOATS, IM_FLOATS);
                f.put(imVertices, b * IM_FLOATS, IM_FLOATS);
                f.put(imVertices, (i + 2) * IM_FLOATS, IM_FLOATS);
            }
        } else {
            ensureSnap(len);
            java.nio.ByteBuffer.wrap(EntityCapture.SNAP).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .asFloatBuffer().put(imVertices, 0, count * IM_FLOATS);
        }
        EntityCapture.snapLen = len;
        EntityCapture.snapMode = mode;
        EntityCapture.snapVertices = vertices;
        EntityCapture.snapStride = IM_FLOATS * 4;
        // IM_ELEMENTS is a constant — copy it, never assign it to the mutable scratch.
        if (EntityCapture.SNAP_ELEMENTS.length < IM_ELEMENTS.length) {
            EntityCapture.SNAP_ELEMENTS = new int[IM_ELEMENTS.length];
        }
        System.arraycopy(IM_ELEMENTS, 0, EntityCapture.SNAP_ELEMENTS, 0, IM_ELEMENTS.length);
        EntityCapture.snapElementCount = IM_ELEMENTS.length;
        if (compilingList != 0) {
            // Display-list compile: retain the emitted vertex run (post any
            // strip expansion, so replay decodes identically). Per-vertex
            // tex/coord/normal is already baked in; matrix ops inside lists
            // are a documented gap. GL_COMPILE stores without executing.
            float[] run = new float[vertices * IM_FLOATS + 2];
            run[0] = Float.intBitsToFloat(mode);
            run[1] = Float.intBitsToFloat(vertices);
            java.nio.ByteBuffer.wrap(EntityCapture.SNAP)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    .get(run, 2, vertices * IM_FLOATS);
            compileRuns.add(run);
            if (!compileExecute) {
                return;
            }
        }
        if (EntityCapture.inEntityPass()) {
            JavaWorldMesh.immediate();
        }
        emit();
    }

    // --- Raw display lists (GlProxy): retained per-list vertex runs, replayed
    // through the normal emit path so call-time state applies — GL semantics.
    private static int compilingList;
    private static boolean compileExecute;
    private static java.util.ArrayList<float[]> compileRuns;
    private static final java.util.HashMap<Integer, java.util.ArrayList<float[]>> LISTS =
            new java.util.HashMap<>();

    /** True while a raw {@code glNewList} block is open — GlProxy bakes
     * intra-list matrix ops into the stored vertices. Foreign-thread calls
     * never participate in the owner's compile state. */
    static boolean compiling() {
        return compilingList != 0 && !foreign();
    }

    public static void listNew(int id, int mode) {
        if (foreign()) {
            return;
        }
        compilingList = id;
        compileExecute = mode == 0x1301; // GL_COMPILE_AND_EXECUTE
        compileRuns = new java.util.ArrayList<>();
        syncElide();
    }

    public static void listEndList() {
        if (foreign()) {
            return;
        }
        if (compilingList != 0) {
            LISTS.put(compilingList, compileRuns);
        }
        compilingList = 0;
        compileRuns = null;
        syncElide();
    }

    public static void listDelete(int base, int range) {
        if (foreign()) {
            return;
        }
        for (int i = 0; i < range; i++) {
            LISTS.remove(base + i);
        }
    }

    public static void listCall(int id) {
        if (foreign()) {
            return;
        }
        rawListCalls++;
        java.util.List<float[]> runs = LISTS.get(id);
        if (runs == null || feed == null) {
            return;
        }
        if (compilingList != 0) {
            // Nested call: fold the callee's runs into the outer list, and
            // still execute when the outer mode is COMPILE_AND_EXECUTE.
            compileRuns.addAll(runs);
            if (!compileExecute) {
                return;
            }
        }
        if (!active && !EntityCapture.inEntityPass()) {
            return;
        }
        for (float[] run : runs) {
            int n = run.length - 2;
            ensureSnap(n * 4);
            java.nio.ByteBuffer.wrap(EntityCapture.SNAP)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    .put(run, 2, n);
            EntityCapture.snapLen = n * 4;
            EntityCapture.snapMode = Float.floatToRawIntBits(run[0]);
            EntityCapture.snapVertices = Float.floatToRawIntBits(run[1]);
            EntityCapture.snapStride = IM_FLOATS * 4;
            if (EntityCapture.SNAP_ELEMENTS.length < IM_ELEMENTS.length) {
                EntityCapture.SNAP_ELEMENTS = new int[IM_ELEMENTS.length];
            }
            System.arraycopy(IM_ELEMENTS, 0, EntityCapture.SNAP_ELEMENTS, 0, IM_ELEMENTS.length);
            EntityCapture.snapElementCount = IM_ELEMENTS.length;
            emit();
        }
    }

    /** Set by GlProxy.glLineWidth — width for the NEXT emitted line primitives. */
    /** The current {@code glLineWidth} in pixels. */
    static float lineWidthValue() {
        return imLineWidth;
    }

    static void lineWidth(float width) {
        if (!foreign()) {
            imLineWidth = width;
        }
    }

    /** Set by GlProxy.glPointSize — size for the NEXT emitted point primitives. */
    static void pointSize(float size) {
        if (!foreign()) {
            imPointSize = size;
        }
    }

    private static float imLineWidth = 1.0f;
    private static float imPointSize = 1.0f;
    /// Last inverted clip matrix — line/point expansions in one frame almost
    /// always share it, so skip the Gauss-Jordan invert when nothing changed.
    private static final float[] LAST_M = new float[16];
    private static float[] lastInv;
    private static boolean lastInvertible;

    private static float[] clipInverse() {
        float[] m = clipMatrix();
        if (lastInv != null || lastInvertible) {
            // Arrays.compare on floats is cheap vs a 4x4 Gauss-Jordan.
            if (java.util.Arrays.equals(m, LAST_M)) {
                return lastInvertible ? lastInv : null;
            }
        }
        float[] inv = clipInverse();
        System.arraycopy(m, 0, LAST_M, 0, 16);
        lastInvertible = inv != null;
        lastInv = inv;
        return inv;
    }
    private static java.nio.IntBuffer VP_INTS;

    /** Screen-space line expansion: project endpoints with the captured
     * modelview+projection, offset perpendicular in NDC by half the pixel
     * width, then unproject. Segment attribute blocks copy from their
     * endpoint, so per-vertex colour/uv survives. */
    private static float[] expandLines(int mode, int count) {
        float[] m = clipMatrix();
        float[] inv = clipInverse();
        if (inv == null) {
            return null;
        }
        float halfW, halfH;
        if (GlStream.live()) {
            halfW = imLineWidth / GlState.viewport()[2]; // half * 2/w
            halfH = imLineWidth / GlState.viewport()[3];
        } else {
            if (VP_INTS == null) {
                VP_INTS = java.nio.ByteBuffer.allocateDirect(64)
                        .order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
            }
            VP_INTS.clear();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, VP_INTS);
            halfW = imLineWidth / (float) VP_INTS.get(2);
            halfH = imLineWidth / (float) VP_INTS.get(3);
        }
        int segments = mode == 1 ? count / 2 : count - 1 + (mode == 2 ? 1 : 0);
        float[] out = new float[segments * 4 * IM_FLOATS];
        int at = 0;
        for (int s = 0; s < segments; s++) {
            int a = mode == 1 ? s * 2 : s;
            int b = mode == 1 ? s * 2 + 1 : (mode == 2 && s == segments - 1) ? 0 : s + 1;
            double[] c0 = mul4(m, imVertices, a * IM_FLOATS);
            double[] c1 = mul4(m, imVertices, b * IM_FLOATS);
            if (c0[3] == 0 || c1[3] == 0) {
                continue;
            }
            double n0x = c0[0] / c0[3], n0y = c0[1] / c0[3];
            double dx = c1[0] / c1[3] - n0x, dy = c1[1] / c1[3] - n0y;
            double len2 = dx * dx + dy * dy;
            if (len2 < 1e-14) {
                continue;
            }
            double invLen = 1.0 / Math.sqrt(len2);
            double ox = -dy * invLen * halfW, oy = dx * invLen * halfH;
            at = writeCorner(out, at, inv, c0, n0x + ox, n0y + oy, a);
            at = writeCorner(out, at, inv, c0, n0x - ox, n0y - oy, a);
            at = writeCorner(out, at, inv, c1, n0x + dx - ox, n0y + dy - oy, b);
            at = writeCorner(out, at, inv, c1, n0x + dx + ox, n0y + dy + oy, b);
        }
        return java.util.Arrays.copyOf(out, at);
    }

    /** Same expansion for {@code GL_POINTS}: each point becomes a screen-space
     * square centred on its projected position. */
    private static float[] expandPoints(int count) {
        float[] m = clipMatrix();
        float[] inv = clipInverse();
        if (inv == null) {
            return null;
        }
        float[] vp = viewport();
        float halfW = imPointSize / vp[0], halfH = imPointSize / vp[1];
        float[] out = new float[count * 4 * IM_FLOATS];
        int at = 0;
        for (int i = 0; i < count; i++) {
            double[] c = mul4(m, imVertices, i * IM_FLOATS);
            if (c[3] == 0) {
                continue;
            }
            double nx = c[0] / c[3], ny = c[1] / c[3];
            at = writeCorner(out, at, inv, c, nx - halfW, ny + halfH, i);
            at = writeCorner(out, at, inv, c, nx - halfW, ny - halfH, i);
            at = writeCorner(out, at, inv, c, nx + halfW, ny - halfH, i);
            at = writeCorner(out, at, inv, c, nx + halfW, ny + halfH, i);
        }
        return java.util.Arrays.copyOf(out, at);
    }

    // --- Raster ops (glDrawPixels/glBitmap): raster position is transformed
    // when set, like GL — the draw emits a textured quad at that window pos.

    static float[] clipMatrix() {
        float[] proj, mv;
        if (GlStream.live()) {
            // The mirror tracks every matrix op — exact, and no driver round-trip.
            proj = GlState.projection();
            mv = GlState.modelview();
        } else {
            proj = new float[16];
            mv = new float[16];
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, FLOATS);
            FLOATS.get(proj);
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, FLOATS);
            FLOATS.get(mv);
        }
        return matMul(proj, mv);
    }

    private static final double[] RASTER = new double[3];

    /** {@code glRasterPos*}: project the vertex to window coords now — GL
     * computes the raster position at set time, not draw time. */
    static void rasterPos(float x, float y, float z) {
        rasterPos(x, y, z, 1.0f);
    }

    /// clip = P*M * (x,y,z,w) — the w divide is clip-space, not model-space.
    static void rasterPos(float x, float y, float z, float w) {
        if (foreign()) {
            return;
        }
        float[] m = clipMatrix();
        float[] vp = viewport();
        double cx = m[0] * x + m[4] * y + m[8] * z + m[12] * w;
        double cy = m[1] * x + m[5] * y + m[9] * z + m[13] * w;
        double cw = m[3] * x + m[7] * y + m[11] * z + m[15] * w;
        if (cw != 0) {
            cx /= cw;
            cy /= cw;
        }
        RASTER[0] = (cx + 1.0) * 0.5 * vp[0];
        RASTER[1] = (cy + 1.0) * 0.5 * vp[1];
    }

    /** {@code glWindowPos*}: direct window coords, no transform. */
    static void windowPos(float x, float y) {
        if (foreign()) {
            return;
        }
        RASTER[0] = x;
        RASTER[1] = y;
    }

    /** {@code glBitmap} advances the raster position by (xmove, ymove) after
     * drawing — applied to the stored window coords. */
    static void rasterAdvance(float dx, float dy) {
        if (foreign()) {
            return;
        }
        RASTER[0] += dx;
        RASTER[1] += dy;
    }

    /** {@code glDrawPixels}/{@code glBitmap} with the source already uploaded
     * and bound as a texture: emit an ortho quad over the raster rect.
     * {@code zoomX}/{@code zoomY} come from {@code glPixelZoom}. */
    public static void rasterQuad(float w, float h, float zoomX, float zoomY) {
        if ((!active && !EntityCapture.inEntityPass()) || feed == null) {
            return;
        }
        float[] m = clipMatrix();
        float[] inv = clipInverse();
        float[] vp = viewport();
        if (inv == null) {
            return;
        }
        double x0 = RASTER[0], y0 = RASTER[1];
        double x1 = x0 + w * zoomX, y1 = y0 + h * zoomY;
        imBegin(7);
        rasterCorner(inv, vp, x0, y0, 0.0f, 0.0f);
        rasterCorner(inv, vp, x1, y0, 1.0f, 0.0f);
        rasterCorner(inv, vp, x1, y1, 1.0f, 1.0f);
        rasterCorner(inv, vp, x0, y1, 0.0f, 1.0f);
        imEnd();
    }

    /** Window-coord corner → NDC → inverse-transform → model-space vertex. */
    private static void rasterCorner(float[] inv, float[] vp, double wx, double wy,
            float s, float t) {
        double nx = wx / vp[0] * 2.0 - 1.0, ny = wy / vp[1] * 2.0 - 1.0;
        double[] c = { nx, ny, 0.0, 1.0 };
        double[] w = mulVec(inv, c);
        imTexCoord(s, t);
        if (w[3] != 0) {
            imVertex((float) (w[0] / w[3]), (float) (w[1] / w[3]), (float) (w[2] / w[3]));
        } else {
            imVertex((float) w[0], (float) w[1], (float) w[2]);
        }
    }

    static float[] viewport() {
        if (GlStream.live()) {
            return new float[] { GlState.viewport()[2], GlState.viewport()[3] };
        }
        if (VP_INTS == null) {
            VP_INTS = java.nio.ByteBuffer.allocateDirect(64)
                    .order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        }
        VP_INTS.clear();
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, VP_INTS);
        return new float[] { VP_INTS.get(2), VP_INTS.get(3) };
    }

    /** NDC corner * w → clip → inverse-transform → model-space, copying the
     * source vertex's tex/colour/normal block. */
    private static int writeCorner(float[] out, int at, float[] inv, double[] clip,
            double nx, double ny, int src) {
        double[] c = { nx * clip[3], ny * clip[3], clip[2], clip[3] };
        double[] w = mulVec(inv, c);
        int s = src * IM_FLOATS;
        System.arraycopy(imVertices, s, out, at, IM_FLOATS);
        if (w[3] != 0) {
            out[at] = (float) (w[0] / w[3]);
            out[at + 1] = (float) (w[1] / w[3]);
            out[at + 2] = (float) (w[2] / w[3]);
        }
        return at + IM_FLOATS;
    }

    private static double[] mul4(float[] m, float[] v, int off) {
        double x = v[off], y = v[off + 1], z = v[off + 2];
        return new double[] {
                m[0] * x + m[4] * y + m[8] * z + m[12],
                m[1] * x + m[5] * y + m[9] * z + m[13],
                m[2] * x + m[6] * y + m[10] * z + m[14],
                m[3] * x + m[7] * y + m[11] * z + m[15] };
    }

    private static double[] mulVec(float[] m, double[] v) {
        double[] o = new double[4];
        for (int r = 0; r < 4; r++) {
            o[r] = m[r] * v[0] + m[4 + r] * v[1] + m[8 + r] * v[2] + m[12 + r] * v[3];
        }
        return o;
    }

    private static float[] matMul(float[] a, float[] b) {
        float[] o = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
        return o;
    }

    private static float[] matInvert(float[] m) {
        double[][] aug = new double[4][8];
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                aug[r][c] = m[c * 4 + r];
            }
            aug[r][4 + r] = 1;
        }
        for (int col = 0; col < 4; col++) {
            int pivot = col;
            for (int r = col + 1; r < 4; r++) {
                if (Math.abs(aug[r][col]) > Math.abs(aug[pivot][col])) {
                    pivot = r;
                }
            }
            if (Math.abs(aug[pivot][col]) < 1e-12) {
                return null;
            }
            double[] tmp = aug[col];
            aug[col] = aug[pivot];
            aug[pivot] = tmp;
            double d = aug[col][col];
            for (int c = 0; c < 8; c++) {
                aug[col][c] /= d;
            }
            for (int r = 0; r < 4; r++) {
                if (r != col) {
                    double f = aug[r][col];
                    for (int c = 0; c < 8; c++) {
                        aug[r][c] -= f * aug[col][c];
                    }
                }
            }
        }
        float[] inv = new float[16];
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                inv[c * 4 + r] = (float) aug[r][4 + c];
            }
        }
        return inv;
    }

    private static void ensureSnap(int len) {
        if (len > EntityCapture.SNAP.length) {
            EntityCapture.SNAP = new byte[Math.max(len, EntityCapture.SNAP.length * 2)];
        }
    }

    /** Enabled channel mask from the packed state flags (bits 9-12 are disabled channels). */
    static int clearColorWriteMask(int stateFlags) {
        return 15 & ~(stateFlags >> 9);
    }

    /** Head of {@code GlStateManager.clear}: preserves ordering with the draws. */
    public static void onClear(int mask) {
        if (foreign()) {
            return;
        }
        flushGroup();
        // The clear must accept every scope that can emit draws: the entity
        // pass captures without the GUI scope being active, and a dropped clear leaves
        // the replay without the framebuffer state the draws were made on.
        if ((!active && !EntityCapture.inEntityPass() && fboLane == 0) || feed == null || mask == 0 || fboBlit > 0
                || (offscreen() && fboLane == 0)) {
            return;
        }
        // The wire format only supports colour (0x4000) and depth (0x100) clears.
        int supported = mask & 0x4100;
        if (supported == 0) {
            return;
        }
        // The Java probe replays depth clears by splitting its render pass at
        // the exact emission point — color clears don't occur mid-frame in
        // practice (the probe only presents complete redraw frames, whose
        // initial state it controls).
        if ((mask & 0x100) != 0) {
            JavaText.depthClear((float) clearD);
        }
        Minecraft mc = Minecraft.getMinecraft();
        float cr = clearR, cg = clearG, cb = clearB, ca = clearA;
        double clearDepth = clearD;
        int[] st = GlState.state();
        int colorMask = clearColorWriteMask(st[0]);
        feed.begin(FeedBuffer.TAG_GUI_CLEAR, 64)
                .putInt(supported).putInt(colorMask)
                .putInt((st[0] & 4) != 0 ? 1 : 0)
                .putInt(fboFb != null ? fboFb.framebufferWidth
                        : fboLane != 0 && fboW > 0 ? fboW : mc.getFramebuffer().framebufferWidth)
                .putInt(fboFb != null ? fboFb.framebufferHeight
                        : fboLane != 0 && fboH > 0 ? fboH : mc.getFramebuffer().framebufferHeight)
                .putInt(GlState.scissorTest() ? 1 : 0)
                .putInts(GlState.scissorBox(), 4)
                .putInt(Float.floatToRawIntBits(cr)).putInt(Float.floatToRawIntBits(cg))
                .putInt(Float.floatToRawIntBits(cb)).putInt(Float.floatToRawIntBits(ca))
                .putInt(Float.floatToRawIntBits((float) clearDepth));
    }

    /** Shadow of the clear colour/depth — fed by the {@code GlStateManager.clearColor} /
     * {@code clearDepth} hooks; the driver queries they replace ran on every glClear. */
    private static float clearR, clearG, clearB, clearA;
    private static double clearD = 1.0;

    public static void clearColor(float r, float g, float b, float a) {
        clearR = r;
        clearG = g;
        clearB = b;
        clearA = a;
    }

    public static void clearDepth(double depth) {
        clearD = depth;
    }

    private static int drawFlags() {
        int flags = 0;
        if (GlState.normalize()) {
            flags |= NORMALIZE;
        }
        if (GlState.rescaleNormal()) {
            flags |= RESCALE;
        }
        if (GlState.shadeModel() == GL11.GL_FLAT) {
            flags |= FLAT;
        }
        if (GlState.scissorTest()) {
            flags |= SCISSOR;
        }
        return flags;
    }

    private static void putMatrix(float[] m) {
        for (int i = 0; i < 16; i++) {
            feed.putInt(Float.floatToRawIntBits(m[i]));
        }
    }

    private static void putColor4() {
        for (int i = 0; i < 4; i++) {
            feed.putInt(Float.floatToRawIntBits(imColor[i]));
        }
    }

    /** The 908-byte draw record: mesh, flags, framebuffer/viewport/scissor, depth range,
     * matrices, colour/normal/lighting vectors, draw state, three texture stages.
     * Texture captures run BEFORE the record begins: captureUnit can emit whole
     * texture-upload records, which would otherwise interleave into this record's
     * payload and desynchronize the tag-less stream. */
    private static void writeDraw(int mesh) {
        writeDrawRecord(FeedBuffer.TAG_GUI_DRAW, mesh, 908);
    }

    private static void writeDrawRecord(int tag, int mesh, long bytes) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityTextures.Binding[] bindings = new EntityTextures.Binding[3];
        for (int unit = 0; unit < bindings.length; unit++) {
            bindings[unit] = EntityTextures.captureUnit(GL13.GL_TEXTURE0 + unit);
        }
        int flags = drawFlags();
        if (reuseState(tag, mesh, bytes, bindings, flags, mc)) {
            return;
        }
        feed.begin(tag, bytes);
        // After begin: it may have flushed, moving where this record starts.
        long recordStart = feed.position() - 8;
        feed.putInt(mesh).putInt(flags)
                .putInt(fboFb != null ? fboFb.framebufferWidth
                        : fboLane != 0 && fboW > 0 ? fboW : mc.getFramebuffer().framebufferWidth)
                .putInt(fboFb != null ? fboFb.framebufferHeight
                        : fboLane != 0 && fboH > 0 ? fboH : mc.getFramebuffer().framebufferHeight);
        feed.putInts(GlState.viewport(), 4);
        feed.putInts(GlState.scissorBox(), 4);
        feed.putInt(Float.floatToRawIntBits(GlState.depthRange(0)))
                .putInt(Float.floatToRawIntBits(GlState.depthRange(1)));
        putMatrix(GlState.projection());
        putMatrix(GlState.modelview());
        putColor4();
        float[] curNormal = imNormalValues();
        for (int i = 0; i < 3; i++) {
            feed.putInt(Float.floatToRawIntBits(curNormal[i]));
        }
        feed.putInt(0);
        // Fixed-function lighting vectors: two directional lights' positions and
        // diffuse colours, the summed ambient (light-model + per-light) and emission.
        for (int light = 0; light < 2; light++) {
            for (int i = 0; i < 4; i++) {
                feed.putInt(Float.floatToRawIntBits(GlState.lightPosition(light)[i]));
            }
        }
        for (int light = 0; light < 2; light++) {
            for (int i = 0; i < 4; i++) {
                feed.putInt(Float.floatToRawIntBits(GlState.lightDiffuse(light)[i]));
            }
        }
        float ar = GlState.lightModelAmbient()[0], ag = GlState.lightModelAmbient()[1],
                ab = GlState.lightModelAmbient()[2];
        for (int light = 0; light < 2; light++) {
            ar += GlState.lightAmbient(light)[0];
            ag += GlState.lightAmbient(light)[1];
            ab += GlState.lightAmbient(light)[2];
        }
        feed.putInt(Float.floatToRawIntBits(ar)).putInt(Float.floatToRawIntBits(ag))
                .putInt(Float.floatToRawIntBits(ab)).putInt(Float.floatToRawIntBits(1.0f));
        for (int i = 0; i < 4; i++) {
            feed.putInt(Float.floatToRawIntBits(GlState.emission()[i]));
        }
        EntityDrawState.writeGui(feed);
        for (int unit = 0; unit < 3; unit++) {
            writeStage(unit, bindings[unit], GlState.texCoord(unit));
        }
        dedupState(tag, mesh, bytes, recordStart);
    }

    // -- GUI state dedup ----------------------------------------------------------

    /** Reuse key: everything the state block is built from outside the per-draw range
     * (which each reference carries fresh). Equal keys mean an identical keyed state. */
    private static final int[] REUSE_KEY = new int[13];
    private static final int[] REUSE_SCRATCH = new int[13];
    /** Hot mirror values (enables, blend/depth/alpha...) compared by value: toggled and
     * restored around every item, so their version alone would always miss. */
    private static final int[] HOT_KEY = new int[GlMirror.HOT_LEN];
    private static final int[] HOT_SCRATCH = new int[GlMirror.HOT_LEN];
    private static int lastStateId = -1;
    private static int lastStateGeneration;
    private static int stateGeneration;

    /** Skips building, copying and hashing the ~900-byte block when nothing it is
     * made of changed since the last record: the reference reuses that state id. */
    private static boolean reuseState(int tag, int mesh, long bytes, EntityTextures.Binding[] bindings, int flags,
            Minecraft mc) {
        // Off the live stream the block reads GL directly; the versions don't cover it.
        if (!STATE_DEDUP || !com.rustvulkan.gl.GlStream.live()) {
            lastStateId = -1;
            return false;
        }
        int[] k = REUSE_SCRATCH;
        // Everything in the block but the per-draw range: transform-free mirror state,
        // projection/texture matrices, bindings, flags and the target size.
        long state = GlState.coldVersion();
        long matrices = GlState.matrixVersion();
        GlState.hotSnapshot(HOT_SCRATCH);
        k[0] = (int) state;
        k[1] = (int) (state >>> 32);
        k[2] = (int) matrices;
        k[3] = (int) (matrices >>> 32);
        k[4] = flags;
        k[5] = fboFb != null ? fboFb.framebufferWidth : fboLane != 0 && fboW > 0 ? fboW : mc.getFramebuffer().framebufferWidth;
        k[6] = fboFb != null ? fboFb.framebufferHeight : fboLane != 0 && fboH > 0 ? fboH : mc.getFramebuffer().framebufferHeight;
        for (int unit = 0; unit < 3; unit++) {
            k[7 + unit * 2] = bindings[unit].texture();
            k[8 + unit * 2] = bindings[unit].sampler();
        }
        if (lastStateId < 0 || lastStateGeneration != stateGeneration || !java.util.Arrays.equals(k, REUSE_KEY)
                || !java.util.Arrays.equals(HOT_SCRATCH, HOT_KEY)) {
            return false;
        }
        // Same state: write only the per-draw range, exactly as writeDrawRecord lays it out.
        feed.begin(FeedBuffer.TAG_GUI_REF, 16 + PER_DRAW.length + (bytes - 908))
                .putInt(tag).putInt(lastStateId).putInt(mesh);
        putMatrix(GlState.modelview());
        putColor4();
        float[] normal = imNormalValues();
        for (int i = 0; i < 3; i++) {
            feed.putInt(Float.floatToRawIntBits(normal[i]));
        }
        feed.putInt(0);
        for (int light = 0; light < 2; light++) {
            for (int i = 0; i < 4; i++) {
                feed.putInt(Float.floatToRawIntBits(GlState.lightPosition(light)[i]));
            }
        }
        return true;
    }

    /** Draw body after the mesh word: everything a run's state is made of. */
    private static final int STATE_BYTES = 900;
    /** Rust's state-table bound ({@code protocol::MAX_GUI_STATES}). */
    private static final int MAX_STATES = 4096;
    private static final boolean STATE_DEDUP = !"false".equals(System.getProperty("rustvulkan.guiStateDedup"));
    private static final byte[] STATE_SCRATCH = new byte[STATE_BYTES];
    private static final StateKey STATE_PROBE = new StateKey(STATE_SCRATCH);
    private static final java.util.HashMap<StateKey, Integer> STATE_IDS = new java.util.HashMap<>();
    private static int nextStateId;

    /** A state block compared by content (the probe wraps the scratch buffer). */
    private static final class StateKey {
        final byte[] bytes;
        int hash;

        StateKey(byte[] bytes) {
            this.bytes = bytes;
        }

        StateKey rehash() {
            hash = java.util.Arrays.hashCode(bytes);
            return this;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof StateKey key && java.util.Arrays.equals(bytes, key.bytes);
        }
    }

    /**
     * Replaces the record just written (a full ~900-byte state block per run) with
     * a reference to a state Rust already holds: GUI runs repeat a handful of
     * states frame after frame, so most records shrink to their mesh word and own
     * payload. A state seen for the first time is defined first (tag 51). The
     * caller's payload continues after the reference header, exactly as it would
     * have after the draw body.
     */
    private static void dedupState(int tag, int mesh, long bytes, long recordStart) {
        if (!STATE_DEDUP) {
            return;
        }
        feed.copyOut(recordStart + 12, STATE_SCRATCH);
        // Per-draw fields travel per reference (protocol GUI_REF_PER_DRAW): keyed with
        // them, every icon position and camera move would mint its own state.
        System.arraycopy(STATE_SCRATCH, PER_DRAW_START, PER_DRAW, 0, PER_DRAW.length);
        java.util.Arrays.fill(STATE_SCRATCH, PER_DRAW_START, PER_DRAW_START + PER_DRAW.length, (byte) 0);
        Integer id = STATE_IDS.get(STATE_PROBE.rehash());
        boolean define = id == null;
        if (define) {
            if (STATE_IDS.size() >= MAX_STATES) {
                // Rare (thousands of distinct states): start over; ids are redefined before reuse.
                STATE_IDS.clear();
                nextStateId = 0;
                stateGeneration++;
            }
            id = nextStateId++;
            StateKey key = new StateKey(STATE_SCRATCH.clone());
            key.hash = STATE_PROBE.hash;
            STATE_IDS.put(key, id);
        }
        feed.rewind(recordStart);
        if (define) {
            feed.begin(FeedBuffer.TAG_GUI_STATE_DEF, 8 + STATE_BYTES).putInt(id).putBytes(STATE_SCRATCH);
        }
        // The reuse key was computed for this record only on the live stream.
        lastStateId = com.rustvulkan.gl.GlStream.live() ? id : -1;
        lastStateGeneration = stateGeneration;
        System.arraycopy(REUSE_SCRATCH, 0, REUSE_KEY, 0, REUSE_KEY.length);
        System.arraycopy(HOT_SCRATCH, 0, HOT_KEY, 0, HOT_KEY.length);
        // Same payload after the header as the full record had after its body (bytes - 908).
        feed.begin(FeedBuffer.TAG_GUI_REF, 16 + PER_DRAW.length + (bytes - 908))
                .putInt(tag).putInt(id).putInt(mesh).putBytes(PER_DRAW);
    }

    /** State-block range a reference carries itself: modelview (116..180), colour
     * (180..196), normal (196..212) and the two light positions (212..244) — lights are
     * set under the camera matrix, so their eye-space positions move with the view. */
    private static final int PER_DRAW_START = 116;
    private static final byte[] PER_DRAW = new byte[128];

    // -- Semantic font feed ---------------------------------------------------

    /** Depth of {@code FontRenderer.renderChar} calls: inside it, {@link #onStateOp}
     * only flushes glyph runs for real binding changes. */
    private static int fontDepth;
    /** Set by {@link #glyph} when it claims a glyph: {@link #imBegin} consumes it
     * into {@link #imGlyphClaim} so {@link #imEnd} knows this quad is covered. */
    private static boolean glyphClaim;
    private static boolean imGlyphClaim;
    /** Pending glyph run: {@code [x bits, y bits, char|flags<<16]} per glyph.
     * char is the UTF-16 code; flag bit 0 = ASCII atlas path, bit 1 = italic. */
    private static final int[] GLYPHS = new int[3 * 512];
    private static int glyphCount;
    private static final int[] GLYPH_PROBE = new int[128];
    private static int glyphProbeLen;
    /** Latest font metrics from {@code onResourceManagerReload}; emitted lazily on
     * the first glyph after the feed attaches. */
    private static int[] fontCharWidth;
    private static byte[] fontGlyphWidth;
    private static boolean fontMetricsPending;

    public static void fontEnter() {
        fontDepth++;
    }

    public static void fontExit() {
        fontDepth--;
    }

    public static boolean hasGlyphs() {
        return glyphCount > 0;
    }

    /** {@link GlStream#emit} hook before each mirror op: a pending glyph run
     * predates the change, so it flushes first and keeps the state the glyphs
     * were emitted under. Inside {@code renderChar} the ops are the suppressed
     * quad's own texcoords — ignored — plus texture binds, which only matter
     * when the binding actually changes (unicode page switch mid-string). */
    public static void onStateOp(int op, int[] args, int at) {
        if (rectCount > 0) {
            flushRects();
        }
        if (glyphCount == 0) {
            return;
        }
        if (fontDepth > 0) {
            if (op == GlStream.MOP_BIND_TEXTURE
                    && args[at + 1] != GlState.boundTexture(GlState.activeUnit())) {
                flushGlyphs();
            }
            return;
        }
        flushGlyphs();
    }

    /** Called by {@link FeedBuffer#begin} before every record so a pending glyph
     * run always precedes the record that follows it in draw order. */
    public static void interleave(int tag) {
        if (screenRecording && !retainable(tag)) {
            screenRetainable = false;
        }
        if (hudRecording && !retainable(tag)) {
            hudRetainable = false;
        }
        if (tag != FeedBuffer.TAG_GUI_RECTS && rectCount > 0) {
            flushRects();
        }
        if (tag != FeedBuffer.TAG_GUI_TEXT && glyphCount > 0) {
            flushGlyphs();
        }
    }

    // -- Semantic Gui helper rects ---------------------------------------------

    /** {@code gui_rects.rs} kinds: drawRect, drawGradientRect, textured modal rects. */
    public static final int RECT_SOLID = 0;
    public static final int RECT_GRADIENT = 1;
    public static final int RECT_TEXTURED = 2;
    private static final int RECT_INTS = 11;
    private static final int RECT_CAP = 256;
    private static final int[] RECTS = new int[RECT_INTS * RECT_CAP];
    private static final int[] RECT_PROBE = new int[128];
    private static int rectCount;
    private static int rectKind;
    private static int rectProbeLen;

    /**
     * Head of a vanilla {@code Gui} helper: queues the rectangle into the pending
     * run and returns true so the caller cancels the helper. That means no
     * BufferBuilder fill, no Tessellator capture and no GL draw. Runs carry the
     * caller's state the way glyph runs do: any state op or other record flushes
     * the run first, and the record's state block is captured at the flush.
     * Declined (vanilla path) outside a live GUI scope, offscreen, while a display
     * list compiles, or with {@code -guirects}.
     */
    public static boolean rect(int kind, float x0, float y0, float x1, float y1, float z,
            float u0, float v0, float u1, float v1, int color0, int color1) {
        if (!active || feed == null || foreign() || offscreen() || compilingList != 0 || fboBlit > 0
                || !VanillaOff.enabled("guirects")) {
            if (GuiStats.enabled) {
                rectDecline(!active ? 0 : feed == null ? 1 : foreign() ? 2 : vpOffscreen ? 3 : fboOffscreen ? 4
                        : compilingList != 0 ? 5 : fboBlit > 0 ? 6 : 7);
            }
            return false;
        }
        if (GuiStats.enabled) {
            rectDecline(8);
        }
        if (rectCount > 0 && (kind != rectKind || rectProbeChanged())) {
            flushRects();
        }
        if (rectCount == 0) {
            // Pending glyphs and a growing Tessellator group predate this rect.
            flushGlyphs();
            flushGroup();
            // Capture the bindings now, while real GL holds exactly this draw's
            // state: the run usually flushes from a state op whose real GL call
            // already ran, so a first-use texture readback at flush time would
            // read the *next* texture (garbled logo/inventory). Later flushes find
            // these textures already sent and read the mirror instead.
            for (int unit = 0; unit < 3; unit++) {
                EntityTextures.captureUnit(GL13.GL_TEXTURE0 + unit);
            }
            rectKind = kind;
            rectProbeLen = probe();
            System.arraycopy(PROBE, 0, RECT_PROBE, 0, rectProbeLen);
        }
        int at = rectCount * RECT_INTS;
        RECTS[at] = Float.floatToRawIntBits(x0);
        RECTS[at + 1] = Float.floatToRawIntBits(y0);
        RECTS[at + 2] = Float.floatToRawIntBits(x1);
        RECTS[at + 3] = Float.floatToRawIntBits(y1);
        RECTS[at + 4] = Float.floatToRawIntBits(z);
        RECTS[at + 5] = Float.floatToRawIntBits(u0);
        RECTS[at + 6] = Float.floatToRawIntBits(v0);
        RECTS[at + 7] = Float.floatToRawIntBits(u1);
        RECTS[at + 8] = Float.floatToRawIntBits(v1);
        RECTS[at + 9] = color0;
        RECTS[at + 10] = color1;
        if (++rectCount == RECT_CAP) {
            flushRects();
        }
        return true;
    }

    /** Stats-only: why helper rects fall back (inactive, no feed, foreign,
     * viewport offscreen, FBO offscreen, list compile, blit, token) vs taken. */
    private static final long[] RECT_DECLINES = new long[9];
    private static long nextRectLog;

    private static void rectDecline(int reason) {
        RECT_DECLINES[reason]++;
        long now = System.currentTimeMillis();
        if (now >= nextRectLog) {
            nextRectLog = now + 5000;
            RustVulkanMod.LOGGER.info("gui rects: inactive {} nofeed {} foreign {} viewport {} fbo {} compile {}"
                    + " blit {} token {} taken {} | frameOpen {} armed {} backlogged {} skippedFrames {}",
                    RECT_DECLINES[0], RECT_DECLINES[1], RECT_DECLINES[2], RECT_DECLINES[3], RECT_DECLINES[4],
                    RECT_DECLINES[5], RECT_DECLINES[6], RECT_DECLINES[7], RECT_DECLINES[8],
                    EntityCapture.frameOpen(), EntityCapture.armed(), NativeRender.backlogged(),
                    EntityCapture.skippedFrames);
            java.util.Arrays.fill(RECT_DECLINES, 0);
        }
    }


    private static boolean rectProbeChanged() {
        int n = probe();
        if (n != rectProbeLen) {
            return true;
        }
        for (int i = 0; i < n; i++) {
            if (PROBE[i] != RECT_PROBE[i]) {
                return true;
            }
        }
        return false;
    }

    /** The run's record: the shared state block (mesh 0), kind, then the rects. */
    static void flushRects() {
        if (foreign()) {
            return;
        }
        int n = rectCount;
        rectCount = 0;
        if (n == 0 || feed == null) {
            return;
        }
        writeDrawRecord(FeedBuffer.TAG_GUI_RECTS, 0, 908 + 8 + 4L * RECT_INTS * n);
        feed.putInt(rectKind).putInt(n);
        for (int i = 0; i < n * RECT_INTS; i++) {
            feed.putInt(RECTS[i]);
        }
    }

    /** {@code FontRendererMixin} hook at each glyph's {@code glBegin}: appends the
     * glyph to the pending run. GL state is identical across a run — any state op
     * flushes it first ({@link GlStream#emit}), so the record carries the state
     * the glyphs were drawn under; the probe compare is a belt for state outside
     * the stream (and cheap while the run is empty anyway). */
    public static void glyph(int packed, float x, float y) {
        if (NameplateCapture.onGlyph(packed, x, y) || SignTextCapture.onGlyph(packed, x, y)) {
            return;
        }
        if (!(active || EntityCapture.inEntityPass()) || feed == null || foreign()) {
            return;
        }
        if (rectCount > 0) {
            flushRects();
        }
        emitFontMetrics();
        if (fontCharWidth == null || fontGlyphWidth == null) {
            // No metrics: Rust cannot expand the quad — leave it to the normal
            // capture path instead of emitting a record that only suppresses.
            return;
        }
        if (glyphCount == 0) {
            // Draws still grouping (a tooltip's gradient box) precede this text.
            flushGroup();
            snapshotProbe();
        } else if (probeChanged()) {
            flushGlyphs();
            snapshotProbe();
        }
        int at = glyphCount * 3;
        GLYPHS[at] = Float.floatToRawIntBits(x);
        GLYPHS[at + 1] = Float.floatToRawIntBits(y);
        GLYPHS[at + 2] = packed;
        glyphClaim = true;
        if (++glyphCount * 3 >= GLYPHS.length) {
            flushGlyphs();
        }
    }

    private static void snapshotProbe() {
        glyphProbeLen = probe();
        System.arraycopy(PROBE, 0, GLYPH_PROBE, 0, glyphProbeLen);
    }

    private static boolean probeChanged() {
        int n = probe();
        if (n != glyphProbeLen) {
            return true;
        }
        for (int i = 0; i < n; i++) {
            if (PROBE[i] != GLYPH_PROBE[i]) {
                return true;
            }
        }
        return false;
    }

    /** The glyph run's draw record: the shared state block with mesh 0 (Rust
     * assigns its generated mesh) followed by the glyph list. A foreign thread
     * must not flush the owner's pending run mid-write — it stays pending for
     * the owner's own flush, matching {@link #glyph}'s gate. */
    public static void flushGlyphs() {
        if (foreign()) {
            return;
        }
        int n = glyphCount;
        glyphCount = 0;
        if (n == 0 || feed == null) {
            return;
        }
        writeDrawRecord(FeedBuffer.TAG_GUI_TEXT, 0, 908 + 4 + 12L * n);
        feed.putInt(n);
        for (int i = 0; i < n; i++) {
            int at = i * 3;
            feed.putInt(GLYPHS[at]).putInt(GLYPHS[at + 1]).putInt(GLYPHS[at + 2]);
        }
    }

    /** Metrics arrive via the reload listener or lazily at {@code fontEnter}
     * (each {@code FontRenderer} carries its own arrays; a different renderer's
     * text just re-emits). Emit them lazily on first use. */
    /** Whether {@link #glyph} would emit right now — the native text path only
     * cancels vanilla when its glyphs land. */
    static boolean textReady() {
        return (active || EntityCapture.inEntityPass()) && feed != null && !foreign()
                && fontCharWidth != null && fontGlyphWidth != null;
    }

    public static int[] fontCharWidth() {
        return fontCharWidth;
    }

    public static byte[] fontGlyphWidth() {
        return fontGlyphWidth;
    }

    public static void fontMetrics(int[] charWidth, byte[] glyphWidth) {
        fontMetrics(charWidth, glyphWidth, false);
    }

    /** Reload hook variant: {@code readGlyphSizes} fills {@code glyphWidth} in
     * place, so identity alone cannot spot post-reload changes — always mark. */
    public static void fontMetricsReloaded(int[] charWidth, byte[] glyphWidth) {
        fontMetrics(charWidth, glyphWidth, true);
    }

    private static void fontMetrics(int[] charWidth, byte[] glyphWidth, boolean force) {
        if (!force && fontCharWidth == charWidth && fontGlyphWidth == glyphWidth) {
            return;
        }
        fontCharWidth = charWidth;
        fontGlyphWidth = glyphWidth;
        fontMetricsPending = true;
    }

    /** Metrics emit for a nameplate-routed glyph — {@link #glyph}'s own emit
     * path is bypassed while the label collects. */
    static void nameplateFontMetrics() {
        emitFontMetrics();
    }

    private static void emitFontMetrics() {
        if (!fontMetricsPending || feed == null) {
            return;
        }
        fontMetricsPending = false;
        if (fontCharWidth == null || fontCharWidth.length != 256
                || fontGlyphWidth == null || fontGlyphWidth.length != 65536) {
            return;
        }
        feed.begin(FeedBuffer.TAG_FONT_METRICS, 1028 + 65536);
        for (int w : fontCharWidth) {
            feed.putInt(w);
        }
        feed.putBytes(fontGlyphWidth);
    }

    // -- Semantic particle feed -------------------------------------------------

    /** Per-particle u32 slots in {@link #PARTICLES}: camera-relative pos[3],
     * scale, angle, prevAngle, uv rect[4], rgba[4], packed lightmap. */
    private static final int PARTICLE_INTS = 15;
    private static int[] PARTICLES = new int[PARTICLE_INTS * 1024];
    private static int particleCount;
    /** Claims whose quad vanilla never built (see {@link #particle}). */
    private static int particleVirtual;
    /** First claim's batch constants: the five billboard basis args, the
     * {@code cameraViewDir} rotation axis, and partial ticks. The semantic
     * record carries one basis — a claim with different args marks the batch
     * dirty so it stays captured (modded renderers could call the base impl
     * with non-vanilla rotations). */
    private static final float[] PARTICLE_BATCH = new float[9];
    private static boolean particleBasisSet, particleBad;
    /** First vertex of each claimed particle's quad in the layer's buffer. */
    private static int[] PARTICLE_STARTS = new int[256];

    /** {@code ParticleMixin} hook at each base {@code Particle.renderParticle}
     * call: claims the four vertices the call appends to the shared batch.
     * {@link #emitImpl(BufferBuilder)} resolves the run at the next draw —
     * semantic only when every vertex in it is claimed. */
    public static boolean particle(Particle p, BufferBuilder buffer, float partial, float rotX, float rotZ,
            float rotYZ, float rotXY, float rotXZ) {
        if (JavaParticles.active()) {
            captureJavaParticle(p, partial, rotX, rotZ, rotYZ, rotXY, rotXZ);
        }
        if (!(active || EntityCapture.inEntityPass()) || feed == null || foreign()) {
            return false;
        }
        if (particleCount == PARTICLE_STARTS.length) {
            PARTICLE_STARTS = java.util.Arrays.copyOf(PARTICLE_STARTS, particleCount * 2);
        }
        // The base call appends its quad's 4 vertices here.
        PARTICLE_STARTS[particleCount] = buffer.getVertexCount();
        ParticleAccessor a = (ParticleAccessor) p;
        float u0, v0, u1, v1;
        TextureAtlasSprite sprite = a.rvTexture();
        if (sprite != null) {
            u0 = sprite.getMinU();
            u1 = sprite.getMaxU();
            v0 = sprite.getMinV();
            v1 = sprite.getMaxV();
        } else {
            u0 = a.rvTexIndexX() / 16.0f;
            u1 = u0 + 0.0624375f;
            v0 = a.rvTexIndexY() / 16.0f;
            v1 = v0 + 0.0624375f;
        }
        Vec3d axis = Particle.cameraViewDir;
        float ax = axis == null ? 0.0f : (float) axis.x;
        float ay = axis == null ? 0.0f : (float) axis.y;
        float az = axis == null ? 0.0f : (float) axis.z;
        float[] basis = PARTICLE_BATCH;
        if (!particleBasisSet) {
            basis[0] = rotX;
            basis[1] = rotZ;
            basis[2] = rotYZ;
            basis[3] = rotXY;
            basis[4] = rotXZ;
            basis[5] = ax;
            basis[6] = ay;
            basis[7] = az;
            basis[8] = partial;
            particleBasisSet = true;
        } else if (!(same(basis[0], rotX) && same(basis[1], rotZ) && same(basis[2], rotYZ) && same(basis[3], rotXY)
                && same(basis[4], rotXZ) && same(basis[5], ax) && same(basis[6], ay) && same(basis[7], az)
                && same(basis[8], partial))) {
            // Same comparison as Arrays.equals(float[]) (raw bits), without a per-particle array.
            particleBad = true;
        }
        // Inside the particle scope this run is resolved by emitImpl at the batch's
        // draw, which emits it semantic: vanilla needn't build the quad at all.
        // Its claim then covers no vertices (-1).
        boolean virtual = active && !EntityCapture.inEntityPass() && !offscreen() && !particleBad
                && buffer.getDrawMode() == 7;
        if (virtual) {
            PARTICLE_STARTS[particleCount] = -1;
            particleVirtual++;
        }
        int at = particleCount * PARTICLE_INTS;
        if (at + PARTICLE_INTS > PARTICLES.length) {
            PARTICLES = java.util.Arrays.copyOf(PARTICLES, PARTICLES.length * 2);
        }
        double t = partial;
        PARTICLES[at] = Float.floatToRawIntBits(
                (float) (a.rvPrevPosX() + (a.rvPosX() - a.rvPrevPosX()) * t - Particle.interpPosX));
        PARTICLES[at + 1] = Float.floatToRawIntBits(
                (float) (a.rvPrevPosY() + (a.rvPosY() - a.rvPrevPosY()) * t - Particle.interpPosY));
        PARTICLES[at + 2] = Float.floatToRawIntBits(
                (float) (a.rvPrevPosZ() + (a.rvPosZ() - a.rvPrevPosZ()) * t - Particle.interpPosZ));
        PARTICLES[at + 3] = Float.floatToRawIntBits(a.rvScale());
        PARTICLES[at + 4] = Float.floatToRawIntBits(a.rvAngle());
        PARTICLES[at + 5] = Float.floatToRawIntBits(a.rvPrevAngle());
        PARTICLES[at + 6] = Float.floatToRawIntBits(u0);
        PARTICLES[at + 7] = Float.floatToRawIntBits(v0);
        PARTICLES[at + 8] = Float.floatToRawIntBits(u1);
        PARTICLES[at + 9] = Float.floatToRawIntBits(v1);
        PARTICLES[at + 10] = Float.floatToRawIntBits(a.rvRed());
        PARTICLES[at + 11] = Float.floatToRawIntBits(a.rvGreen());
        PARTICLES[at + 12] = Float.floatToRawIntBits(a.rvBlue());
        PARTICLES[at + 13] = Float.floatToRawIntBits(a.rvAlpha());
        PARTICLES[at + 14] = p.getBrightnessForRender(partial);
        particleCount++;
        return virtual;
    }

    /** Java-renderer tap: the same authoritative state the wire record packs,
     * sent to {@link JavaParticles} — camera-relative interpolated position
     * exactly as vanilla's {@code renderParticle} computes it. */
    private static void captureJavaParticle(Particle p, float partial, float rotX, float rotZ,
            float rotYZ, float rotXY, float rotXZ) {
        ParticleAccessor a = (ParticleAccessor) p;
        TextureAtlasSprite sprite = a.rvTexture();
        float u0, v0, u1, v1;
        if (sprite != null) {
            u0 = sprite.getMinU();
            u1 = sprite.getMaxU();
            v0 = sprite.getMinV();
            v1 = sprite.getMaxV();
        } else {
            u0 = a.rvTexIndexX() / 16.0f;
            u1 = u0 + 0.0624375f;
            v0 = a.rvTexIndexY() / 16.0f;
            v1 = v0 + 0.0624375f;
        }
        Vec3d axis = Particle.cameraViewDir;
        double t = partial;
        int texture = com.rustvulkan.gl.GlState.texture2d(0) ? com.rustvulkan.gl.GlState.boundTexture(0) : 0;
        if (texture > 0) {
            com.rustvulkan.javagpu.JavaTextures.captureRebinding(texture, 0);
        }
        JavaParticles.capture(
                a.rvPrevPosX() + (a.rvPosX() - a.rvPrevPosX()) * t - Particle.interpPosX,
                a.rvPrevPosY() + (a.rvPosY() - a.rvPrevPosY()) * t - Particle.interpPosY,
                a.rvPrevPosZ() + (a.rvPosZ() - a.rvPrevPosZ()) * t - Particle.interpPosZ,
                a.rvScale(), a.rvAngle(), a.rvPrevAngle(), u0, v0, u1, v1,
                a.rvRed(), a.rvGreen(), a.rvBlue(), a.rvAlpha(),
                p.getBrightnessForRender(partial), texture,
                rotX, rotZ, rotYZ, rotXY, rotXZ,
                axis == null ? 0.0f : (float) axis.x,
                axis == null ? 0.0f : (float) axis.y,
                axis == null ? 0.0f : (float) axis.z,
                partial);
    }

    private static boolean same(float a, float b) {
        return Float.floatToIntBits(a) == Float.floatToIntBits(b);
    }

    private static void clearParticleRun() {
        particleCount = 0;
        particleVirtual = 0;
        particleBasisSet = false;
        particleBad = false;
    }

    /** The batch's draw record: the shared state block with mesh 0 (Rust
     * assigns its generated mesh) followed by the basis and particle list. */
    private static void emitParticles(int n) {
        writeDrawRecord(FeedBuffer.TAG_PARTICLES, 0, 908 + 40 + 60L * n);
        for (float f : PARTICLE_BATCH) {
            feed.putInt(Float.floatToRawIntBits(f));
        }
        feed.putInt(n);
        feed.putInts(PARTICLES, n * PARTICLE_INTS);
    }

    private static void writeStage(int unit, EntityTextures.Binding binding, float[] coords) {
        int flags = GlState.texture2d(unit) ? TEXTURE_ENABLED : 0;
        if (binding.texture() > 0 && EntityTextures.noAlpha(binding.texture())) {
            flags |= TEXTURE_RGB;
        }
        float[] matrix = GlState.textureMatrix(unit);
        int glint = glintPass(matrix);
        if (glint != 0) {
            flags |= glint == 1 ? GLINT_A : GLINT_B;
            matrix = matrix.clone();
            // The sweep lives in the x translation and changes every frame;
            // Rust fills it back in from its clock.
            matrix[12] = 0F;
        }
        feed.putInt(binding.texture()).putInt(binding.sampler()).putInt(flags);
        putMatrix(matrix);
        // Current texture coordinates are per-unit state (glMultiTexCoord): the
        // first-person item's lightmap UV lives on unit 1 with no vertex attribute.
        for (float c : coords) {
            feed.putInt(Float.floatToRawIntBits(c));
        }
        int mode = GlState.texEnvMode(unit);
        feed.putInt(mode);
        if (mode == GL_COMBINE) {
            feed.putInt(GlState.texEnvInt(unit, GL_COMBINE_RGB, GL_MODULATE))
                    .putInt(GlState.texEnvInt(unit, GL_COMBINE_ALPHA, GL_MODULATE));
            for (int pname : new int[] {GL_SOURCE0_RGB, GL_SOURCE1_RGB, GL_SOURCE2_RGB}) {
                feed.putInt(GlState.texEnvInt(unit, pname, GL_TEXTURE));
            }
            for (int pname : new int[] {GL_SOURCE0_ALPHA, GL_SOURCE1_ALPHA, GL_SOURCE2_ALPHA}) {
                feed.putInt(GlState.texEnvInt(unit, pname, GL_TEXTURE));
            }
            for (int pname : new int[] {GL_OPERAND0_RGB, GL_OPERAND1_RGB, GL_OPERAND2_RGB}) {
                feed.putInt(GlState.texEnvInt(unit, pname, GL_SRC_COLOR));
            }
            for (int pname : new int[] {GL_OPERAND0_ALPHA, GL_OPERAND1_ALPHA, GL_OPERAND2_ALPHA}) {
                feed.putInt(GlState.texEnvInt(unit, pname, GL_SRC_ALPHA));
            }
            // rgb_scale/alpha_scale are wire enums (1|2|4), not float bits.
            feed.putInt((int) GlState.texEnvFloat(unit, GL_RGB_SCALE, 1.0f))
                    .putInt((int) GlState.texEnvFloat(unit, GL_ALPHA_SCALE, 1.0f));
            for (int i = 0; i < 4; i++) {
                feed.putInt(Float.floatToRawIntBits(GlState.texEnvColor(unit)[i]));
            }
        } else {
            // COMBINE fields are unused for fixed-function modes but must stay valid.
            feed.putInt(GL_MODULATE).putInt(GL_MODULATE);
            feed.putInts(new int[] {GL_TEXTURE, GL_PREVIOUS, GL_CONSTANT}, 3);
            feed.putInts(new int[] {GL_TEXTURE, GL_PREVIOUS, GL_CONSTANT}, 3);
            feed.putInts(new int[] {GL_SRC_COLOR, GL_SRC_COLOR, GL_SRC_ALPHA}, 3);
            feed.putInts(new int[] {GL_SRC_ALPHA, GL_SRC_ALPHA, GL_SRC_ALPHA}, 3);
            feed.putInt(1).putInt(1);
            feed.putInts(new int[4], 4);
        }
    }

    /** Which vanilla enchant-glint sweep this texture matrix is (0 = neither):
     * RenderItem.renderEffect builds scale(8)*translate(t,0,0)*rotate(-50deg)
     * for the 3 s pass and rotate(10deg) for the 4.873 s pass; only the x
     * translation (index 12) varies frame to frame. */
    private static int glintPass(float[] m) {
        if (m[2] != 0F || m[3] != 0F || m[6] != 0F || m[7] != 0F || m[8] != 0F || m[9] != 0F
                || m[10] != 8F || m[11] != 0F || m[13] != 0F || m[14] != 0F || m[15] != 1F
                || Math.abs(m[12]) > 1.02F) {
            return 0;
        }
        if (Math.abs(m[0] - 5.1423F) < 0.01F && Math.abs(m[1] + 6.1284F) < 0.01F
                && Math.abs(m[4] - 6.1284F) < 0.01F && Math.abs(m[5] - 5.1423F) < 0.01F) {
            return 1;
        }
        if (Math.abs(m[0] - 7.8785F) < 0.01F && Math.abs(m[1] - 1.3892F) < 0.01F
                && Math.abs(m[4] + 1.3892F) < 0.01F && Math.abs(m[5] - 7.8785F) < 0.01F) {
            return 2;
        }
        return 0;
    }

}
