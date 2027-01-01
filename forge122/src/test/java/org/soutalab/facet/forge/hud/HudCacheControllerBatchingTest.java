package org.soutalab.facet.forge.hud;

import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link HudCacheController}'s consecutive cached-element batching on MISS frames:
 * cached elements stay redirected across element boundaries without toggling back to main on
 * every {@code Post} event, while Live elements and user-excluded elements strictly restore
 * main-target recording before any non-cached draw can run. Since the 2026-12-07 ruling,
 * {@code Post(ALL)} is itself cached: {@code beforePostAll()} keeps (or re-enters) the back
 * face on MISS frames, {@code shouldSkipPostAll()} lets the mixin skip the bus post entirely
 * on HIT frames, a POST_ALL/ALL exclusion returns it to Live, and {@code frameEnd} is the seat
 * that always restores main-target recording.
 */
class HudCacheControllerBatchingTest {

    private static final class RecordingBridge implements HudCacheController.RuntimeBridge {
        boolean canSkip;
        boolean rebuilding;
        boolean cycleActive;
        boolean presentable;
        boolean compositeWired = true;
        org.soutalab.facet.vulkan.hud.HudPassPartition.Range range;
        boolean redirectActive;
        final List<Boolean> transitions = new ArrayList<>();
        int frameEnds;
        int abandons;
        int composites;
        boolean throwOnComposite;
        long cycles;
        int structuralInvalidations;
        int liveDraws;
        int captures;
        int cachedSkips;
        int gatedSkips;
        int transitionSkips;
        int preAllSkips;
        int preAllCaptures;
        int preAllLiveDraws;
        int postAllSkips;
        int postAllCaptures;
        int postAllLiveDraws;
        boolean hotbarLiveState;
        Boolean hotbarPendingState;

        @Override
        public org.soutalab.facet.vulkan.hud.HudPassPartition.Range currentPassRange() {
            return this.range;
        }

        @Override
        public boolean presentable() {
            return this.presentable;
        }

        @Override
        public boolean compositeWired() {
            return this.compositeWired;
        }

        @Override
        public boolean canSkipCachedElements() {
            return this.canSkip;
        }

        @Override
        public boolean rebuilding() {
            return this.rebuilding;
        }

        @Override
        public boolean cycleActive() {
            return this.cycleActive;
        }

        @Override
        public void setRedirectToBackFace(boolean active) {
            if (this.redirectActive != active) {
                this.redirectActive = active;
                this.transitions.add(active);
            }
        }

        @Override
        public void onFrameEnd(long guiNanos) {
            this.frameEnds++;
        }

        @Override
        public void abandonPass() {
            this.abandons++;
        }

        @Override
        public void compositeFrontIfReady() {
            this.composites++;
            if (this.throwOnComposite) {
                throw new IllegalStateException("composite failed");
            }
        }

        @Override public long cyclesCompleted() { return this.cycles; }
        @Override public void invalidateStructural() { this.structuralInvalidations++; }
        int currentElementSlot = -1;
        String currentElementName;
        int elementClears;

        @Override public void noteCurrentElement(int slot, String name) {
            this.currentElementSlot = slot;
            this.currentElementName = name;
        }

        @Override public void clearCurrentElement() {
            this.currentElementSlot = -1;
            this.currentElementName = null;
            this.elementClears++;
        }

        @Override public void noteLiveElementDraw() { this.liveDraws++; }
        @Override public void noteCachedElementCapture() { this.captures++; }
        @Override public void noteCachedElementSkip() { this.cachedSkips++; }
        @Override public void noteGatedElementSkip() { this.gatedSkips++; }
        @Override public void noteHotbarTransitionSkip() { this.transitionSkips++; }
        @Override public void notePreAllSkipped() { this.preAllSkips++; }
        @Override public void notePreAllCaptured() { this.preAllCaptures++; }
        @Override public void notePreAllLiveDraw() { this.preAllLiveDraws++; }
        @Override public void notePostAllSkipped() { this.postAllSkips++; }
        @Override public void notePostAllCaptured() { this.postAllCaptures++; }
        @Override public void notePostAllLiveDraw() { this.postAllLiveDraws++; }
        @Override public void noteHotbarLiveState(boolean liveAnimated, Boolean transitionPending) {
            this.hotbarLiveState = liveAnimated;
            this.hotbarPendingState = transitionPending;
        }
    }

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static ItemStack glintingStack() {
        Item item = new Item() {
            @Override
            public boolean hasEffect(ItemStack stack) {
                return true;
            }
        };
        return new ItemStack(item, 1);
    }

    private static ItemStack stackWithEffect(Boolean effect) {
        Item item = new Item() {
            @Override
            public boolean hasEffect(ItemStack stack) {
                if (effect == null) {
                    throw new IllegalStateException("stub hasEffect failure");
                }
                return effect.booleanValue();
            }
        };
        return new ItemStack(item, 1);
    }

    private static IBakedModel stubModel(boolean builtIn, boolean animated, boolean hasQuad) {
        TextureAtlasSprite sprite = new TextureAtlasSprite("facet:test") {
            @Override
            public boolean hasAnimationMetadata() {
                return animated;
            }
        };
        List<BakedQuad> quads = hasQuad
                ? List.of(new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true,
                        DefaultVertexFormats.ITEM))
                : Collections.emptyList();
        return new IBakedModel() {
            @Override
            public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
                return side == null ? quads : Collections.emptyList();
            }

            @Override public boolean isAmbientOcclusion() { return true; }
            @Override public boolean isGui3d() { return false; }
            @Override public boolean isBuiltInRenderer() { return builtIn; }
            @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
            @Override public ItemCameraTransforms getItemCameraTransforms() {
                return ItemCameraTransforms.DEFAULT;
            }
            @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        };
    }

    /** Pending live state after one capture HOTBAR draw noting {@code stack}/{@code model}. */
    private static Boolean observeHotbarDraw(ItemStack stack, IBakedModel model) {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 15);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        controller.noteGuiItemDraw(stack, model);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        return controller.pendingHotbarLive();
    }

    private static HudCacheController animatedHotbarController(RecordingBridge bridge) {
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.noteHotbarObservation(true);
        controller.beginHotbarTransitionFrame();
        bridge.cycles++;
        controller.frameEnd(1L);
        controller.setActiveForTest(true);
        return controller;
    }

    private static RenderGameOverlayEvent.Pre pre(ElementType type) {
        return new RenderGameOverlayEvent.Pre(new RenderGameOverlayEvent(0.0f, null), type) {
            @Override
            public boolean isCancelable() {
                return true;
            }
        };
    }

    private static RenderGameOverlayEvent.Post post(ElementType type) {
        return new RenderGameOverlayEvent.Post(new RenderGameOverlayEvent(0.0f, null), type);
    }

    @AfterEach
    void clearExclusions() {
        HudCacheController.setLiveExclusionsOverride(null);
    }

    @Test
    void consecutiveCachedElementsBatchIntoSingleBackFaceWindow() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        controller.onOverlayPre(pre(ElementType.ALL));
        assertFalse(bridge.redirectActive);

        ElementType[] cachedRun = {
                ElementType.BOSSHEALTH,
                ElementType.HEALTH,
                ElementType.ARMOR,
                ElementType.FOOD,
                ElementType.AIR,
                ElementType.EXPERIENCE,
                ElementType.CHAT
        };
        for (ElementType type : cachedRun) {
            controller.onOverlayPre(pre(type));
            assertTrue(bridge.redirectActive, type + " must draw into back face during rebuild");
            controller.onOverlayPost(post(type));
            assertTrue(bridge.redirectActive, "Post(" + type + ") must not split the back-face window");
        }

        assertEquals(List.of(true), bridge.transitions,
                "7 consecutive cached elements must trigger only one redirect-on transition");

        // Post(ALL) is cached by default: beforePostAll keeps the back face, the Post(ALL)
        // event itself no longer restores main, and frameEnd is the restoring seat.
        controller.beforePostAll();
        assertTrue(bridge.redirectActive, "beforePostAll on a MISS frame must keep the back face");
        controller.onOverlayPost(post(ElementType.ALL));
        assertTrue(bridge.redirectActive, "Post(ALL) must not restore main-target recording");
        controller.frameEnd(99L);
        assertFalse(bridge.redirectActive, "frameEnd must restore main-target recording");
        assertEquals(List.of(true, false), bridge.transitions);
    }

    @Test
    void allIsABracketMarkerNotALiveElement() {
        // Item 18 (FIX0841-2026-12-08): ALL must not be classified Live - the
        // Post(ALL) contract (isPostAllCached) is the only ALL decision, and
        // Pre(ALL) is redirect-neutral even on a HIT frame (cancelling it would
        // skip the whole overlay, Live elements included).
        assertFalse(HudCacheController.isLiveElement(ElementType.ALL, java.util.Set.of()));
        RecordingBridge bridge = new RecordingBridge();
        bridge.canSkip = true;
        bridge.rebuilding = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        RenderGameOverlayEvent.Pre all = pre(ElementType.ALL);
        controller.onOverlayPre(all);
        assertFalse(all.isCanceled(), "Pre(ALL) must never be cancelled by the element gate");
        assertTrue(bridge.transitions.isEmpty(), "Pre(ALL) must not touch the redirect");
    }

    @Test
    void bossInfoPreInheritsOuterBossHealthDecision() {
        // #3365 (R2-3): GuiBossOverlay posts a nested BOSSINFO Pre per bar inside
        // BOSSHEALTH. BOSSINFO holds no capture slot and is not always-Live, so
        // re-deciding it inflated the capture counter per bar and defeated a
        // BOSSHEALTH user exclusion (redirect back on rebuild, cancel on HIT).
        // Like ALL, its Pre must be neutral in every outer shape.
        // Capture shape: outer captures once; inner bars change nothing.
        RecordingBridge capture = new RecordingBridge();
        capture.rebuilding = true;
        HudCacheController captureController = new HudCacheController(capture);
        captureController.setActiveForTest(true);
        captureController.onOverlayPre(pre(ElementType.BOSSHEALTH));
        assertTrue(capture.redirectActive);
        assertEquals(1, capture.captures);
        for (int bar = 0; bar < 2; bar++) {
            RenderGameOverlayEvent.Pre bossInfo = pre(ElementType.BOSSINFO);
            captureController.onOverlayPre(bossInfo);
            assertFalse(bossInfo.isCanceled(), "BOSSINFO must not be cancelled during capture");
        }
        assertEquals(List.of(true), capture.transitions, "BOSSINFO must not touch the redirect");
        assertEquals(1, capture.captures, "BOSSINFO must not inflate the capture counter");
        assertEquals(0, capture.liveDraws + capture.cachedSkips + capture.gatedSkips);

        // HIT shape: BOSSINFO Pre is never cancelled or counted.
        RecordingBridge hit = new RecordingBridge();
        hit.canSkip = true;
        HudCacheController hitController = new HudCacheController(hit);
        hitController.setActiveForTest(true);
        RenderGameOverlayEvent.Pre hitBossInfo = pre(ElementType.BOSSINFO);
        hitController.onOverlayPre(hitBossInfo);
        assertFalse(hitBossInfo.isCanceled(), "BOSSINFO must not be cancelled on a HIT frame");
        assertTrue(hit.transitions.isEmpty(), "BOSSINFO must not touch the redirect on HIT");
        assertEquals(0, hit.captures + hit.liveDraws + hit.cachedSkips + hit.gatedSkips);

        // User-excluded outer shape: BOSSHEALTH excluded (Live) on both a
        // rebuilding frame and a HIT frame; inner bars stay live on main.
        HudCacheController.setLiveExclusionsOverride(List.of("BOSSHEALTH"));
        for (boolean canSkip : new boolean[] {false, true}) {
            RecordingBridge excluded = new RecordingBridge();
            excluded.rebuilding = true;
            excluded.canSkip = canSkip;
            HudCacheController excludedController = new HudCacheController(excluded);
            excludedController.setActiveForTest(true);
            RenderGameOverlayEvent.Pre outer = pre(ElementType.BOSSHEALTH);
            excludedController.onOverlayPre(outer);
            assertFalse(outer.isCanceled(), "excluded BOSSHEALTH draws live");
            assertFalse(excluded.redirectActive);
            assertEquals(1, excluded.liveDraws);
            RenderGameOverlayEvent.Pre bossInfo = pre(ElementType.BOSSINFO);
            excludedController.onOverlayPre(bossInfo);
            assertFalse(bossInfo.isCanceled(),
                    "BOSSINFO must not defeat the BOSSHEALTH exclusion (canSkip=" + canSkip + ")");
            assertFalse(excluded.redirectActive,
                    "BOSSINFO must not redirect an excluded boss bar into the back face");
            assertEquals(1, excluded.liveDraws, "BOSSINFO must not be counted");
            assertEquals(0, excluded.captures + excluded.cachedSkips + excluded.gatedSkips);
        }

        // BOSSINFO-only exclusion must not pull bars out of an outer capture.
        HudCacheController.setLiveExclusionsOverride(List.of("BOSSINFO"));
        RecordingBridge innerExcluded = new RecordingBridge();
        innerExcluded.rebuilding = true;
        HudCacheController innerController = new HudCacheController(innerExcluded);
        innerController.setActiveForTest(true);
        innerController.onOverlayPre(pre(ElementType.BOSSHEALTH));
        RenderGameOverlayEvent.Pre innerBossInfo = pre(ElementType.BOSSINFO);
        innerController.onOverlayPre(innerBossInfo);
        assertFalse(innerBossInfo.isCanceled());
        assertTrue(innerExcluded.redirectActive,
                "BOSSINFO exclusion must not restore main mid-capture");
        assertEquals(List.of(true), innerExcluded.transitions);
        assertEquals(1, innerExcluded.captures);
        assertEquals(0, innerExcluded.liveDraws);
    }

    @Test
    void postAllSkipAndCaptureFollowTheDefaultAndExclusionContract() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // Default (no exclusion): HIT skips Post(ALL) entirely, MISS captures into back face.
        bridge.canSkip = true;
        assertTrue(controller.shouldSkipPostAll(), "HIT frame must skip Post(ALL) by default");
        bridge.canSkip = false;
        bridge.rebuilding = true;
        assertFalse(controller.shouldSkipPostAll());
        controller.beforePostAll();
        assertTrue(bridge.redirectActive, "MISS frame must capture Post(ALL) into the back face");

        // Excluded via POST_ALL: Live - no skip, and beforePostAll returns to main.
        HudCacheController.setLiveExclusionsOverride(List.of("POST_ALL"));
        bridge.canSkip = true;
        assertFalse(controller.shouldSkipPostAll(), "POST_ALL exclusion must disable the skip");
        controller.beforePostAll();
        assertFalse(bridge.redirectActive, "POST_ALL exclusion must draw Post(ALL) live on main");

        // Excluded via ALL: same Live contract.
        HudCacheController.setLiveExclusionsOverride(List.of("ALL"));
        assertFalse(controller.shouldSkipPostAll(), "ALL exclusion must disable the skip");
        bridge.rebuilding = true;
        controller.beforePostAll();
        assertFalse(bridge.redirectActive, "ALL exclusion must draw Post(ALL) live on main");
    }

    @Test
    void refreshDueHonoursSub20HzIntervalsInsteadOfWorldTick() {
        long t0 = 1_000_000_000L;
        long ms = 1_000_000L;
        assertTrue(HudCacheController.refreshDue(0L, t0, 10), "first frame must refresh");
        assertFalse(HudCacheController.refreshDue(t0, t0 + 50 * ms, 10),
                "10 Hz must not refresh at the 20 Hz world-tick boundary (50 ms)");
        assertTrue(HudCacheController.refreshDue(t0, t0 + 100 * ms, 10),
                "10 Hz must refresh at its own 100 ms interval");
        assertTrue(HudCacheController.refreshDue(t0, t0 + 50 * ms, 20),
                "default 20 Hz still refreshes at 50 ms (one tick)");
        assertFalse(HudCacheController.refreshDue(t0, t0 + 49 * ms, 20));
    }

    @Test
    void liveElementsAndExclusionsAlwaysRestoreMainTargetBeforeDrawing() {
        HudCacheController.setLiveExclusionsOverride(List.of("HOTBAR"));
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // Excluded element (HOTBAR) is Live -> stays on main.
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        assertFalse(bridge.redirectActive);
        controller.onOverlayPost(post(ElementType.HOTBAR));

        // Cached element -> enters back face.
        controller.onOverlayPre(pre(ElementType.HEALTH));
        assertTrue(bridge.redirectActive);
        controller.onOverlayPost(post(ElementType.HEALTH));

        // Live element (CROSSHAIRS) -> exits back face before drawing.
        controller.onOverlayPre(pre(ElementType.CROSSHAIRS));
        assertFalse(bridge.redirectActive, "Live element CROSSHAIRS must never draw into back face");
        controller.onOverlayPost(post(ElementType.CROSSHAIRS));
        assertFalse(bridge.redirectActive);

        // Next consecutive cached elements -> re-enter once and stay batched.
        controller.onOverlayPre(pre(ElementType.FOOD));
        assertTrue(bridge.redirectActive);
        controller.onOverlayPost(post(ElementType.FOOD));
        controller.onOverlayPre(pre(ElementType.EXPERIENCE));
        assertTrue(bridge.redirectActive);
        controller.onOverlayPost(post(ElementType.EXPERIENCE));

        // Live element (DEBUG) -> exits back face.
        controller.onOverlayPre(pre(ElementType.DEBUG));
        assertFalse(bridge.redirectActive, "Live element DEBUG must never draw into back face");
        controller.onOverlayPost(post(ElementType.DEBUG));

        // Cached element at tail without Post(ALL) -> frameEnd must still restore main target.
        controller.onOverlayPre(pre(ElementType.SUBTITLES));
        assertTrue(bridge.redirectActive);
        controller.onOverlayPost(post(ElementType.SUBTITLES));
        controller.frameEnd(1234L);
        assertFalse(bridge.redirectActive, "frameEnd must always restore main-target recording");
        assertEquals(1, bridge.frameEnds);
        assertEquals(1, bridge.composites);
        assertEquals(List.of(true, false, true, false, true, false), bridge.transitions);
    }

    @Test
    void hitFrameCancelsCachedElementsWithoutRedirecting() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.canSkip = true;
        bridge.rebuilding = false;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        RenderGameOverlayEvent.Pre health = pre(ElementType.HEALTH);
        controller.onOverlayPre(health);
        assertTrue(health.isCanceled());
        assertFalse(bridge.redirectActive);

        RenderGameOverlayEvent.Pre crosshairs = pre(ElementType.CROSSHAIRS);
        controller.onOverlayPre(crosshairs);
        assertFalse(crosshairs.isCanceled());
        assertFalse(bridge.redirectActive);
        assertTrue(bridge.transitions.isEmpty());
    }

    @Test
    void passSplitSuppressesOutOfPassElementsBehindACompletedFrontFace() {
        // q-facet-v040-1365: on a rebuilding frame whose pass range covers only slots
        // [0,2) (HOTBAR, HEALTH), an out-of-pass cached element (CHAT, slot 10) is
        // suppressed for this frame - the completed front face covers it - while an
        // in-pass element captures into the back face as before.
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        RenderGameOverlayEvent.Pre health = pre(ElementType.HEALTH);
        controller.onOverlayPre(health);
        assertFalse(health.isCanceled(), "in-pass element must not be suppressed");
        assertTrue(bridge.redirectActive, "in-pass element must capture into the back face");

        RenderGameOverlayEvent.Pre chat = pre(ElementType.CHAT);
        controller.onOverlayPre(chat);
        assertTrue(chat.isCanceled(), "out-of-pass element must be suppressed for this frame");
        assertFalse(bridge.redirectActive, "suppressed element must not draw into the back face");

        // Post(ALL) holds the last slot (14), outside [0,2): skipped on this pass, and
        // beforePostAll must not re-enter the back face for it.
        assertTrue(controller.shouldSkipPostAll(), "Post(ALL) outside the pass must be skipped");
        controller.beforePostAll();
        assertFalse(bridge.redirectActive, "Post(ALL) outside the pass must not capture");

        // A pass covering the Post(ALL) slot captures it again.
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                HudCacheController.POST_ALL_SLOT, HudCacheController.CAPTURE_SLOT_COUNT);
        assertFalse(controller.shouldSkipPostAll());
        controller.beforePostAll();
        assertTrue(bridge.redirectActive, "Post(ALL) inside the pass must capture into the back face");
    }

    @Test
    void passSplitNeverGatesWithoutACompletedFrontFace() {
        // First cycle after enable: no front face exists to cover a suppressed element,
        // so even with a narrow range every cached element captures (no presentation hole).
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = false;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 1);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        RenderGameOverlayEvent.Pre chat = pre(ElementType.CHAT);
        controller.onOverlayPre(chat);
        assertFalse(chat.isCanceled(), "without a front face nothing may be suppressed");
        assertTrue(bridge.redirectActive, "without a front face every element captures");
        assertFalse(controller.shouldSkipPostAll(),
                "without a front face Post(ALL) must not be skipped on a rebuilding frame");
    }

    @Test
    void passSplitNeverGatesWithoutACompositeSeat() {
        // A presentable front face nobody composites cannot cover a suppressed element:
        // with the composite seat unwired, out-of-pass elements and Post(ALL) must draw
        // (the redirect no-ops unwired, so they land on main), never gate-skip.
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.compositeWired = false;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        RenderGameOverlayEvent.Pre chat = pre(ElementType.CHAT);
        controller.onOverlayPre(chat);
        assertFalse(chat.isCanceled(),
                "unwired composite must not suppress an out-of-pass element");
        assertEquals(0, bridge.gatedSkips);
        assertFalse(controller.shouldSkipPostAll(),
                "unwired composite must not skip Post(ALL) on a rebuilding frame");
        assertEquals(0, bridge.postAllSkips);
    }

    @Test
    void glintObservedInActualHotbarDrawTransitionsLiveAfterExcludingCycle() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 15);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // Outside HOTBAR, a glinting GUI item draw must not change classification.
        controller.noteGuiItemDraw(glintingStack(), null);
        assertEquals(null, controller.pendingHotbarLive());

        // Capture draw observes glint; applied state stays cached until the
        // transition cycle excluding HOTBAR completes.
        RenderGameOverlayEvent.Pre capture = pre(ElementType.HOTBAR);
        controller.onOverlayPre(capture);
        assertFalse(capture.isCanceled());
        assertTrue(bridge.redirectActive);
        assertEquals(1, bridge.captures);
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertFalse(controller.hotbarLiveAnimated());
        assertEquals(Boolean.TRUE, controller.pendingHotbarLive());
        assertEquals(0, bridge.structuralInvalidations);

        controller.beginHotbarTransitionFrame();
        controller.beginHotbarTransitionFrame();
        assertEquals(1, bridge.structuralInvalidations,
                "toggle-on spends exactly one structural invalidation");
        // Non-final pass: the old front face composites this frame, so HOTBAR
        // is suppressed behind it.
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        RenderGameOverlayEvent.Pre suppressed = pre(ElementType.HOTBAR);
        controller.onOverlayPre(suppressed);
        assertTrue(suppressed.isCanceled(),
                "old front face presents HOTBAR during the excluding cycle");
        assertFalse(bridge.redirectActive);
        assertEquals(1, bridge.transitionSkips);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(Boolean.TRUE, controller.pendingHotbarLive(),
                "suppressed HOTBAR must not commit a false observation");

        // Final pass: frame end flips and composites the new face, which
        // excludes HOTBAR, in this same frame. Suppressing here would drop
        // the hotbar for one frame, so it draws live, still uncaptured.
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        RenderGameOverlayEvent.Pre finalPass = pre(ElementType.HOTBAR);
        controller.onOverlayPre(finalPass);
        assertFalse(finalPass.isCanceled(),
                "final transition pass must not drop HOTBAR behind the flipping face");
        assertFalse(bridge.redirectActive,
                "final transition pass draws live, excluded from capture");
        assertEquals(1, bridge.liveDraws);
        assertEquals(1, bridge.transitionSkips);
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));

        bridge.cycles++;
        controller.frameEnd(1L);
        assertTrue(controller.hotbarLiveAnimated());
        assertEquals(null, controller.pendingHotbarLive());
        assertTrue(bridge.hotbarLiveState);
        assertEquals(null, bridge.hotbarPendingState);

        // HIT frame: HOTBAR draws live, other cached elements still skip.
        controller.setActiveForTest(true);
        bridge.rebuilding = false;
        bridge.canSkip = true;
        RenderGameOverlayEvent.Pre live = pre(ElementType.HOTBAR);
        controller.onOverlayPre(live);
        assertFalse(live.isCanceled());
        assertEquals(2, bridge.liveDraws);
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        RenderGameOverlayEvent.Pre health = pre(ElementType.HEALTH);
        controller.onOverlayPre(health);
        assertTrue(health.isCanceled(), "animated HOTBAR must not live-exclude other elements");
        assertEquals(1, bridge.cachedSkips);
    }

    @Test
    void animatedHotbarToggleOffCapturesOnlyOnFinalPass() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.presentable = true;
        HudCacheController controller = animatedHotbarController(bridge);
        assertTrue(controller.hotbarLiveAnimated());
        int invalidationsBefore = bridge.structuralInvalidations;

        controller.noteHotbarObservation(false);
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive());
        controller.beginHotbarTransitionFrame();
        controller.beginHotbarTransitionFrame();
        assertEquals(invalidationsBefore + 1, bridge.structuralInvalidations,
                "toggle-off spends exactly one structural invalidation");

        // Non-final pass: front face excludes HOTBAR, so it stays live.
        bridge.rebuilding = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        RenderGameOverlayEvent.Pre live = pre(ElementType.HOTBAR);
        controller.onOverlayPre(live);
        assertFalse(live.isCanceled());
        assertFalse(bridge.redirectActive);
        assertEquals(1, bridge.liveDraws);
        controller.frameEnd(1L);
        controller.setActiveForTest(true);
        assertTrue(controller.hotbarLiveAnimated(),
                "non-final pass must not apply cached classification early");

        // Final pass captures HOTBAR; completion flips/composites same frame.
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        RenderGameOverlayEvent.Pre capture = pre(ElementType.HOTBAR);
        controller.onOverlayPre(capture);
        assertFalse(capture.isCanceled());
        assertTrue(bridge.redirectActive, "final pass must capture HOTBAR into back face");
        assertEquals(1, bridge.captures);
        bridge.cycles++;
        controller.frameEnd(1L);
        assertFalse(controller.hotbarLiveAnimated());
        assertEquals(null, controller.pendingHotbarLive());

        controller.setActiveForTest(true);
        bridge.rebuilding = false;
        bridge.canSkip = true;
        RenderGameOverlayEvent.Pre skipped = pre(ElementType.HOTBAR);
        controller.onOverlayPre(skipped);
        assertTrue(skipped.isCanceled(), "clear HOTBAR returns to cached HIT skip");
        assertEquals(1, bridge.cachedSkips);
    }

    @Test
    void pendingToggleOffCancelsWhenAnimatedContentReturns() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = animatedHotbarController(bridge);
        controller.noteHotbarObservation(false);
        controller.beginHotbarTransitionFrame();
        int invalidations = bridge.structuralInvalidations;
        controller.noteHotbarObservation(true);
        assertEquals(null, controller.pendingHotbarLive());
        assertTrue(controller.hotbarLiveAnimated());
        controller.beginHotbarTransitionFrame();
        assertEquals(invalidations, bridge.structuralInvalidations,
                "cancelled transition must not spend another invalidation");
    }

    @Test
    void toggleOnFlipBackDuringStartedCycleKeepsPendingUntilFlip() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.noteHotbarObservation(true);
        controller.beginHotbarTransitionFrame();

        // Final pass draws live; content flipped back meanwhile. The cycle
        // still flips to a face excluding HOTBAR, so pending must survive.
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(Boolean.TRUE, controller.pendingHotbarLive(),
                "started excluding cycle must not be cancelled by flip-back");
        assertFalse(controller.hotbarLiveAnimated());

        bridge.cycles++;
        controller.frameEnd(1L);
        assertTrue(controller.hotbarLiveAnimated(),
                "pending applies when the excluding cycle flips");
        assertEquals(null, controller.pendingHotbarLive());

        // Next live observation schedules the reverse transition.
        controller.setActiveForTest(true);
        controller.noteHotbarObservation(false);
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive());
    }

    @Test
    void toggleOffFlipBackOnFinalCapturePassKeepsPendingUntilFlip() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.presentable = true;
        HudCacheController controller = animatedHotbarController(bridge);
        controller.noteHotbarObservation(false);
        controller.beginHotbarTransitionFrame();

        bridge.rebuilding = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        assertTrue(bridge.redirectActive, "final pass captures HOTBAR");
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive(),
                "captured final pass must not be cancelled by flip-back");

        bridge.cycles++;
        controller.frameEnd(1L);
        assertFalse(controller.hotbarLiveAnimated());
        assertEquals(null, controller.pendingHotbarLive());
    }

    @Test
    void userRemovalAnimatedOnFinalCapturePassKeepsPendingUntilFlip() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        HudCacheController.setLiveExclusionsOverride(List.of("HOTBAR"));
        controller.beginHotbarTransitionFrame();
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        controller.onOverlayPost(post(ElementType.HOTBAR));

        HudCacheController.setLiveExclusionsOverride(null);
        controller.beginHotbarTransitionFrame();
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive());
        bridge.rebuilding = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        assertTrue(bridge.redirectActive, "final pass captures HOTBAR");
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive(),
                "going live over the just-captured face would double-draw");
        assertFalse(controller.hotbarLiveAnimated());

        bridge.cycles++;
        controller.frameEnd(1L);
        assertFalse(controller.hotbarLiveAnimated());
        assertEquals(null, controller.pendingHotbarLive());
    }

    @Test
    void pendingToggleOnDrawsLiveWhenNoFrontFaceCanCoverSuppression() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = false;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 1);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.noteHotbarObservation(true);
        controller.beginHotbarTransitionFrame();

        RenderGameOverlayEvent.Pre hotbar = pre(ElementType.HOTBAR);
        controller.onOverlayPre(hotbar);
        assertFalse(hotbar.isCanceled(),
                "first-cycle/resize shape must not hole HOTBAR behind no front face");
        assertFalse(bridge.redirectActive,
                "pending-live HOTBAR is excluded from capture even when drawn live");
        assertEquals(1, bridge.liveDraws);
        assertEquals(0, bridge.transitionSkips);
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        bridge.cycles++;
        controller.frameEnd(1L);
        assertTrue(controller.hotbarLiveAnimated());
    }

    @Test
    void pendingToggleOnDrawsLiveWhenNoCompositeSeatPresentsFrontFace() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.compositeWired = false;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.noteHotbarObservation(true);
        controller.beginHotbarTransitionFrame();

        RenderGameOverlayEvent.Pre hotbar = pre(ElementType.HOTBAR);
        controller.onOverlayPre(hotbar);
        assertFalse(hotbar.isCanceled(),
                "a front face nobody composites cannot cover a suppression");
        assertFalse(bridge.redirectActive);
        assertEquals(1, bridge.liveDraws);
        assertEquals(0, bridge.transitionSkips);
    }

    @Test
    void userHotbarExclusionRemovalOwesFinalPassCapture() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        HudCacheController.setLiveExclusionsOverride(List.of("HOTBAR"));
        controller.beginHotbarTransitionFrame();
        assertEquals(1, bridge.structuralInvalidations);
        RenderGameOverlayEvent.Pre userLive = pre(ElementType.HOTBAR);
        controller.onOverlayPre(userLive);
        assertFalse(userLive.isCanceled());
        controller.onOverlayPost(post(ElementType.HOTBAR));

        HudCacheController.setLiveExclusionsOverride(null);
        controller.beginHotbarTransitionFrame();
        assertEquals(Boolean.FALSE, controller.pendingHotbarLive(),
                "front face excluded user-live HOTBAR, so removal owes capture");
        assertEquals(2, bridge.structuralInvalidations);
        bridge.rebuilding = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        RenderGameOverlayEvent.Pre live = pre(ElementType.HOTBAR);
        controller.onOverlayPre(live);
        assertFalse(live.isCanceled());
        assertFalse(bridge.redirectActive);
        controller.frameEnd(1L);
        controller.setActiveForTest(true);
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                10, HudCacheController.CAPTURE_SLOT_COUNT);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        assertTrue(bridge.redirectActive);
        bridge.cycles++;
        controller.frameEnd(1L);
        assertEquals(null, controller.pendingHotbarLive());
        assertFalse(controller.hotbarLiveAnimated());
    }

    @Test
    void animatedContentObservedUnderUserExclusionDoesNotSuppressHotbarAfterRemoval() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // HOTBAR becomes user-live before any draw observes its new glinting
        // content. The excluding cycle is single-pass, so it completes (and the
        // front face flips to one without HOTBAR) on this same frame.
        HudCacheController.setLiveExclusionsOverride(List.of("HOTBAR"));
        controller.beginHotbarTransitionFrame();
        RenderGameOverlayEvent.Pre userLive = pre(ElementType.HOTBAR);
        controller.onOverlayPre(userLive);
        assertFalse(userLive.isCanceled());
        controller.noteGuiItemDraw(glintingStack(), null);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        bridge.cycles++;
        controller.frameEnd(1L);
        controller.setActiveForTest(true);

        // The exclusion is removed (via a screen, so no active frame head ran
        // in between) and the next cycle is multi-pass. Its non-final passes
        // composite the front face that already excludes HOTBAR, so suppressing
        // HOTBAR behind it would drop the hotbar for those frames.
        HudCacheController.setLiveExclusionsOverride(null);
        controller.beginHotbarTransitionFrame();
        bridge.rebuilding = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        int liveDrawsBefore = bridge.liveDraws;
        RenderGameOverlayEvent.Pre hotbar = pre(ElementType.HOTBAR);
        controller.onOverlayPre(hotbar);
        assertFalse(hotbar.isCanceled(),
                "front face already excludes HOTBAR, so it must draw live, not be suppressed");
        assertFalse(bridge.redirectActive);
        assertEquals(liveDrawsBefore + 1, bridge.liveDraws);
        assertEquals(0, bridge.transitionSkips);
        assertTrue(controller.hotbarLiveAnimated(),
                "observation under user exclusion is absorbed into the applied state");
        assertEquals(null, controller.pendingHotbarLive(),
                "no toggle-on transition is owed over an already-excluding face");
    }

    @Test
    void elementAndPostAllCountersCountEachDecisionExactlyOnce() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        bridge.canSkip = true;
        controller.onOverlayPre(pre(ElementType.HEALTH));
        controller.onOverlayPre(pre(ElementType.CROSSHAIRS));
        assertTrue(controller.shouldSkipPostAll());

        bridge.canSkip = false;
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(0, 2);
        controller.onOverlayPre(pre(ElementType.HEALTH));
        controller.onOverlayPre(pre(ElementType.CHAT));
        assertTrue(controller.shouldSkipPostAll(), "Post(ALL) slot is gated on this pass");

        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                HudCacheController.POST_ALL_SLOT, HudCacheController.CAPTURE_SLOT_COUNT);
        assertFalse(controller.shouldSkipPostAll());
        controller.beforePostAll();

        HudCacheController.setLiveExclusionsOverride(List.of("POST_ALL"));
        bridge.canSkip = true;
        assertFalse(controller.shouldSkipPostAll());
        controller.beforePostAll();

        assertEquals(1, bridge.cachedSkips);
        assertEquals(1, bridge.liveDraws);
        assertEquals(1, bridge.captures);
        assertEquals(1, bridge.gatedSkips);
        assertEquals(2, bridge.postAllSkips);
        assertEquals(1, bridge.postAllCaptures);
        assertEquals(1, bridge.postAllLiveDraws);
    }

    /**
     * Drives the LOWEST abort seat the way the bus would after a later listener
     * cancelled Pre(ALL). Reflective so this contract fails by assertion, not by
     * compilation, on a controller without the seat; the seat's priority and
     * receiveCanceled shape are pinned by the annotation test below. (Posting to a
     * real EventBus cannot drive this in the unit environment: registration
     * silently no-ops without an active mod container, verified by empty
     * listener lists on MinecraftForge.EVENT_BUS.)
     */
    private static void deliverPreAllToAbortSeat(
            HudCacheController controller, RenderGameOverlayEvent.Pre event) throws Exception {
        try {
            Method seat = HudCacheController.class.getMethod(
                    "onOverlayPreAllCancelled", RenderGameOverlayEvent.Pre.class);
            seat.invoke(controller, event);
        } catch (NoSuchMethodException missingSeat) {
            // No abort seat: the frame-end assertions below are the failure.
        }
    }

    @Test
    void laterListenerCancellingPreAllAbortsFrameWithoutCompositeOrPassCompletion()
            throws Exception {
        // Forge's pre(ALL) gate returns from renderGameOverlay when a later listener
        // cancels it: no element and no Post(ALL) runs, but frameHead already started
        // a pass and the RETURN seat still fires frameEnd. The frame must present
        // nothing cached over the hidden HUD and must abandon, not complete, the pass
        // (completing a final pass would flip to a face missing that pass's elements).
        // Calls below run in bus priority order: Facet's HIGHEST gate, a NORMAL
        // whole-HUD-hide listener, then Facet's LOWEST abort seat.
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        RenderGameOverlayEvent.Pre all = pre(ElementType.ALL);
        controller.onOverlayPre(all);
        assertFalse(all.isCanceled(), "Facet's gate never cancels Pre(ALL) itself");
        all.setCanceled(true);
        deliverPreAllToAbortSeat(controller, all);
        controller.frameEnd(1L);
        assertEquals(0, bridge.composites,
                "cached HUD must not composite over a frame another mod hid");
        assertEquals(0, bridge.frameEnds, "the pass must not complete as if captured");
        assertEquals(1, bridge.abandons, "the pass must be abandoned exactly once");
        assertFalse(bridge.redirectActive);

        // Neighbour: the next normal frame is unaffected.
        controller.setActiveForTest(true);
        controller.onOverlayPre(pre(ElementType.ALL));
        controller.onOverlayPre(pre(ElementType.HEALTH));
        controller.frameEnd(1L);
        assertEquals(1, bridge.composites, "normal frame still composites");
        assertEquals(1, bridge.frameEnds, "normal frame still completes its pass");
        assertEquals(1, bridge.abandons);

        // Neighbour: if a still-later listener un-cancels Pre(ALL) and elements run,
        // the overlay proceeded, so the abort mark must not suppress that frame.
        controller.setActiveForTest(true);
        RenderGameOverlayEvent.Pre uncancelled = pre(ElementType.ALL);
        controller.onOverlayPre(uncancelled);
        uncancelled.setCanceled(true);
        deliverPreAllToAbortSeat(controller, uncancelled);
        controller.onOverlayPre(pre(ElementType.HEALTH));
        controller.frameEnd(1L);
        assertEquals(2, bridge.composites,
                "an overlay that proceeded after Pre(ALL) must present normally");
        assertEquals(2, bridge.frameEnds);
        assertEquals(1, bridge.abandons);
    }

    @Test
    void preAllCancelSeatRunsAtLowestPriorityReceivingCancelledEvents() throws Exception {
        // Default handlers never run on a cancelled event, so the abort seat only
        // works as LOWEST + receiveCanceled: it must observe the final cancellation
        // state after every ordinary listener has had its say.
        Method seat = HudCacheController.class.getMethod(
                "onOverlayPreAllCancelled", RenderGameOverlayEvent.Pre.class);
        SubscribeEvent annotation = seat.getAnnotation(SubscribeEvent.class);
        assertEquals(EventPriority.LOWEST, annotation.priority());
        assertTrue(annotation.receiveCanceled(),
                "the Pre(ALL) abort seat must receive cancelled events");
    }

    @Test
    void liveExclusionChangesInvalidateFrontFaceExceptHotbarOnlyAndNoChange() {
        // #3377: HOTBAR has a transition seat, but every other element and
        // Post(ALL) reclassify instantly while the completed front face was
        // built under the old set - adding an exclusion double-draws over the
        // captured copy, removing one holes the element behind a face that
        // excludes it. A non-HOTBAR change must therefore spend one structural
        // invalidation; HOTBAR-only changes keep the existing seat, an
        // unchanged re-push (settings Apply) must not invalidate, and the
        // startup push (no front face, no cycle in flight) must not either -
        // the first cycle builds under the new set anyway.
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);

        // Startup shape: nothing presentable, nothing rebuilding.
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "POST_ALL"));
        assertEquals(0, bridge.structuralInvalidations,
                "first push before any front face exists must not invalidate");
        assertFalse(controller.isPostAllCached());

        // Behind a completed front face, removing exclusions invalidates once.
        bridge.presentable = true;
        controller.applyLiveExclusionsOverride(null);
        assertEquals(1, bridge.structuralInvalidations,
                "removing HEALTH/POST_ALL exclusions must rebuild the excluding face");
        assertTrue(controller.isPostAllCached());

        // Adding an exclusion invalidates once; re-pushing the same set in
        // another case/spelling does not.
        controller.applyLiveExclusionsOverride(List.of("HEALTH"));
        assertEquals(2, bridge.structuralInvalidations,
                "adding a HEALTH exclusion must rebuild the capturing face");
        controller.applyLiveExclusionsOverride(List.of(" health "));
        assertEquals(2, bridge.structuralInvalidations,
                "unchanged re-push must not invalidate");

        // Post(ALL) + Pre(ALL) add invalidates; swapping (POST_ALL, PRE_ALL) and ALL
        // is the same classification and must not.
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "POST_ALL"));
        assertEquals(3, bridge.structuralInvalidations,
                "adding a POST_ALL exclusion must invalidate");
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "POST_ALL", "PRE_ALL"));
        assertEquals(4, bridge.structuralInvalidations,
                "adding a PRE_ALL exclusion must invalidate");
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "ALL"));
        assertEquals(4, bridge.structuralInvalidations,
                "POST_ALL + PRE_ALL -> ALL is the same classification");

        // HOTBAR-only changes keep the transition seat: no invalidation here
        // (beginHotbarTransitionFrame spends its own, covered above).
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "ALL", "HOTBAR"));
        assertEquals(4, bridge.structuralInvalidations,
                "HOTBAR-only add must not invalidate in the setter");
        controller.applyLiveExclusionsOverride(List.of("HEALTH", "ALL"));
        assertEquals(4, bridge.structuralInvalidations,
                "HOTBAR-only remove must not invalidate in the setter");

        // Mid-cycle with no presentable face yet (first cycle): the in-flight
        // cycle captured slots under the old classification, so the change
        // still invalidates and abandons the mixed cycle.
        bridge.presentable = false;
        bridge.rebuilding = true;
        bridge.cycleActive = true;
        controller.applyLiveExclusionsOverride(null);
        assertEquals(5, bridge.structuralInvalidations,
                "change during a rebuild must abandon the mixed-classification cycle");

        // Between pass frames of that first cycle: no pass is in flight
        // (rebuilding false) and no face is presentable yet, but the cycle
        // is still active and its earlier passes already captured under the
        // old set. Adding an exclusion here must still invalidate, or the
        // flipped face presents the captured element under its live draw.
        bridge.rebuilding = false;
        controller.applyLiveExclusionsOverride(List.of("HEALTH"));
        assertEquals(6, bridge.structuralInvalidations,
                "change between pass frames of an active cycle must abandon it");

        // No face and no active cycle (a merely pending cycle builds under
        // the new set): still no invalidation.
        bridge.cycleActive = false;
        controller.applyLiveExclusionsOverride(null);
        assertEquals(6, bridge.structuralInvalidations,
                "change with no face and no active cycle must not invalidate");
    }

    @Test
    void builtInOrQuadLessGlintDoesNotLiveExcludeHotbar() {
        // Vanilla RenderItem.renderItem draws the foil only in the non-built-in
        // branch, and renderEffect re-renders the model's quads: an enchanted
        // built-in-renderer item (shield/chest/shulker) or a quad-less model
        // draws no glint pixels, so it must not live-exclude the whole hotbar.
        assertEquals(null, observeHotbarDraw(stackWithEffect(true), stubModel(true, false, false)),
                "enchanted built-in quad-less model draws no foil");
        assertEquals(null, observeHotbarDraw(stackWithEffect(true), stubModel(true, false, true)),
                "enchanted built-in model draws no foil even with quads");
        assertEquals(null, observeHotbarDraw(stackWithEffect(true), stubModel(false, false, false)),
                "enchanted quad-less model draws no foil");
        assertEquals(Boolean.TRUE, observeHotbarDraw(stackWithEffect(true), stubModel(false, false, true)),
                "enchanted model with quads still live-excludes for the foil");
    }

    @Test
    void builtInAnimatedQuadsDoNotLiveExcludeHotbar() {
        // A built-in-renderer model is drawn by its TEISR; its quads are never
        // rendered, so an animated sprite on them animates no presented pixel.
        // (TEISR animation itself is the separate proposal awaiting Souta.)
        assertEquals(null, observeHotbarDraw(stackWithEffect(false), stubModel(true, true, true)),
                "built-in model's animated quads are never drawn");
        assertEquals(Boolean.TRUE, observeHotbarDraw(stackWithEffect(false), stubModel(false, true, true)),
                "non-built-in animated model still live-excludes");
    }

    @Test
    void throwingHasEffectDoesNotSuppressAnimatedCheck() {
        assertEquals(Boolean.TRUE, observeHotbarDraw(stackWithEffect(null), stubModel(false, true, true)),
                "animated model behind a throwing hasEffect still live-excludes");
        assertEquals(null, observeHotbarDraw(stackWithEffect(null), stubModel(false, false, true)),
                "throwing hasEffect with a static model neither throws nor live-excludes");
    }

    @Test
    void onOverlayPostRunsAtHighestPriorityBeforeModAllPostListeners() throws Exception {
        Method postMethod = HudCacheController.class.getMethod("onOverlayPost", RenderGameOverlayEvent.Post.class);
        SubscribeEvent annotation = postMethod.getAnnotation(SubscribeEvent.class);
        assertEquals(EventPriority.HIGHEST, annotation.priority(),
                "per-element Post handlers keep HIGHEST priority so no Post event can observe a stale redirect state");
    }

    // The annotation's priority is the contract here: Forge's bus orders Post
    // listeners by it, and the attribution extension (q-2571) is exactly the
    // statement that the element window outlives every ordinary Post listener.
    @Test
    void onOverlayPostCloseRunsAtLowestPriority() throws Exception {
        Method closeMethod = HudCacheController.class.getMethod(
                "onOverlayPostClose", RenderGameOverlayEvent.Post.class);
        SubscribeEvent annotation = closeMethod.getAnnotation(SubscribeEvent.class);
        assertEquals(EventPriority.LOWEST, annotation.priority(),
                "the element window must close only after all Post listeners for the element drew");
    }

    @Test
    void postListenersDrawInsideTheElementWindowUntilPostClose() {
        // Bus order simulated by hand: Facet's HIGHEST Post seat, then another
        // mod's Post listener draw (the MiniMapOverlayHandler seat), then
        // Facet's LOWEST close. The mod draw must still see the element window
        // open, so the recorder attributes its groups to ALL, not NONE.
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        controller.beforePostAll();
        assertEquals(ElementType.ALL.ordinal(), bridge.currentElementSlot,
                "beforePostAll opens the ALL window");

        controller.onOverlayPost(post(ElementType.ALL));
        assertEquals(ElementType.ALL.ordinal(), bridge.currentElementSlot,
                "the HIGHEST Post seat must not close the window before mod Post listeners draw");
        assertEquals(0, bridge.elementClears);

        controller.onOverlayPostClose(post(ElementType.ALL));
        assertEquals(-1, bridge.currentElementSlot,
                "the LOWEST close ends the element window after the Post dispatch");
        assertEquals(1, bridge.elementClears);
    }

    @Test
    void bossInfoPostCloseDoesNotClearTheOuterBossHealthWindow() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        controller.onOverlayPre(pre(ElementType.BOSSHEALTH));
        assertEquals(ElementType.BOSSHEALTH.ordinal(), bridge.currentElementSlot);
        controller.onOverlayPostClose(post(ElementType.BOSSINFO));
        assertEquals(ElementType.BOSSHEALTH.ordinal(), bridge.currentElementSlot,
                "a nested BOSSINFO Post must not re-attribute the outer element's groups to NONE");
        controller.onOverlayPostClose(post(ElementType.BOSSHEALTH));
        assertEquals(-1, bridge.currentElementSlot);
    }

    /**
     * A HOTBAR capture draw that never pairs with its Post or frame end, as left
     * behind when an exception escapes the overlay draw: depth 1, an animated
     * observation gathered, and the redirect still on the back face.
     */
    private static HudCacheController leakedHotbarDraw(RecordingBridge bridge) {
        bridge.rebuilding = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.onOverlayPre(pre(ElementType.HOTBAR));
        controller.noteGuiItemDraw(glintingStack(), null);
        assertTrue(bridge.redirectActive, "setup: HOTBAR capture must redirect to the back face");
        return controller;
    }

    @Test
    void frameHeadClearsLeakedHotbarDepthAndRedirectBeforeBypassReturn() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = leakedHotbarDraw(bridge);

        // Next frame's head; the cache-enabled override is unset in tests, so this
        // takes frameHead's first bypass early return. The leaked state must still
        // be cleared there, not perpetuated by the bypass frame.
        controller.frameHead();
        assertFalse(bridge.redirectActive,
                "frameHead must restore main-target recording even on a bypass frame");

        // Depth is back to 0: a HOTBAR Post with no matching Pre commits nothing,
        // so the leaked animated observation cannot schedule a live transition.
        controller.setActiveForTest(true);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(null, controller.pendingHotbarLive(),
                "leaked hotbar depth must not commit its stale observation next frame");
        assertFalse(controller.hotbarLiveAnimated());
    }

    @Test
    void frameEndOnInactiveFrameRestoresRedirectWithoutCompositing() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = leakedHotbarDraw(bridge);
        controller.setActiveForTest(false);

        controller.frameEnd(1L);
        assertFalse(bridge.redirectActive,
                "frameEnd must restore main-target recording even when inactive");
        assertEquals(0, bridge.frameEnds,
                "inactive frameEnd must not run the runtime frame end (bypass seat)");
        assertEquals(0, bridge.composites,
                "inactive frameEnd must not composite (bypass seat)");

        controller.setActiveForTest(true);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(null, controller.pendingHotbarLive(),
                "inactive frameEnd must clear the leaked hotbar depth");
    }

    @Test
    void frameEndClearsDepthAndActiveWhenCompositeThrows() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = leakedHotbarDraw(bridge);
        bridge.throwOnComposite = true;

        assertThrows(IllegalStateException.class, () -> controller.frameEnd(1L));
        assertFalse(bridge.redirectActive,
                "redirect restore must happen before the throwing composite");

        // Active and depth were reset despite the throw: a second frameEnd takes
        // the inactive path (no second composite) and a stray HOTBAR Post commits
        // no stale observation.
        bridge.throwOnComposite = false;
        controller.frameEnd(1L);
        assertEquals(1, bridge.composites,
                "active must be cleared even when composite throws");
        controller.setActiveForTest(true);
        controller.onOverlayPost(post(ElementType.HOTBAR));
        assertEquals(null, controller.pendingHotbarLive(),
                "depth must be cleared even when composite throws");
    }

    @Test
    void preAllSkipAndCaptureFollowTheDefaultAndExclusionContract() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // Default (no exclusion): HIT skips Pre(ALL), MISS captures into back face,
        // and afterPreAll restores main-target recording.
        bridge.canSkip = true;
        assertTrue(controller.shouldSkipPreAll(), "HIT frame must skip Pre(ALL) by default");
        assertEquals(1, bridge.preAllSkips);

        bridge.canSkip = false;
        bridge.rebuilding = true;
        assertFalse(controller.shouldSkipPreAll());
        controller.beforePreAll();
        assertTrue(bridge.redirectActive, "MISS frame must capture Pre(ALL) into back face");
        assertEquals(1, bridge.preAllCaptures);
        controller.afterPreAll();
        assertFalse(bridge.redirectActive, "afterPreAll must restore main-target recording");

        // Excluded via PRE_ALL: Live - never skipped, draws on main.
        HudCacheController.setLiveExclusionsOverride(List.of("PRE_ALL"));
        bridge.canSkip = true;
        assertFalse(controller.shouldSkipPreAll(), "PRE_ALL exclusion must not skip");
        bridge.canSkip = false;
        bridge.rebuilding = true;
        controller.beforePreAll();
        assertFalse(bridge.redirectActive, "PRE_ALL exclusion must draw live on main");
        assertEquals(1, bridge.preAllLiveDraws);

        // Excluded via ALL: also Live.
        HudCacheController.setLiveExclusionsOverride(List.of("ALL"));
        bridge.canSkip = true;
        assertFalse(controller.shouldSkipPreAll(), "ALL exclusion must not skip Pre(ALL)");
        assertFalse(controller.isPreAllCached());
    }

    @Test
    void preAllMultiPassGatingSkipsOutsideSlotAndCapturesInside() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                0, HudCacheController.POST_ALL_SLOT);
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        assertTrue(controller.shouldSkipPreAll(),
                "Pre(ALL) outside current pass range must be gated-skipped");
        assertEquals(1, bridge.preAllSkips);

        bridge.range = new org.soutalab.facet.vulkan.hud.HudPassPartition.Range(
                HudCacheController.POST_ALL_SLOT, HudCacheController.CAPTURE_SLOT_COUNT);
        assertFalse(controller.shouldSkipPreAll(),
                "Pre(ALL) inside current pass range must not be skipped");
        controller.beforePreAll();
        assertTrue(bridge.redirectActive, "Pre(ALL) inside range must capture into back face");
        assertEquals(1, bridge.preAllCaptures);
        controller.afterPreAll();
        assertFalse(bridge.redirectActive);
    }

    @Test
    void preAllCaptureThinningSkipsUntilRegisteredIntervalElapses() {
        // The registered interval arithmetic (PREREG-STEP-B2 section 2): 500 ms,
        // first capture always due, due again exactly at the interval.
        assertTrue(HudCacheController.preAllCaptureDue(0L, 123L));
        assertFalse(HudCacheController.preAllCaptureDue(
                1_000_000L, 1_000_000L + 499_999_999L));
        assertTrue(HudCacheController.preAllCaptureDue(
                1_000_000L, 1_000_000L + HudCacheController.PRE_ALL_CAPTURE_INTERVAL_NANOS));

        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        assertFalse(controller.shouldSkipPreAll(), "the first capture is always due");
        controller.beforePreAll();
        assertEquals(1, bridge.preAllCaptures);
        controller.afterPreAll();

        assertTrue(controller.shouldSkipPreAll(),
                "a capture frame inside the 500 ms interval must thin to a skip");
        assertEquals(1, bridge.preAllSkips);
        assertEquals(1, bridge.preAllCaptures, "a thinned frame must not capture again");
    }

    @Test
    void preAllCaptureThinningNeverAppliesWithoutPresentableFrontFace() {
        RecordingBridge bridge = new RecordingBridge();
        bridge.rebuilding = true;
        bridge.presentable = true;
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);
        controller.beforePreAll();
        assertEquals(1, bridge.preAllCaptures);

        bridge.presentable = false;
        assertFalse(controller.shouldSkipPreAll(),
                "no front face covers a suppressed Pre(ALL): thinning must not engage");
    }

    @Test
    void preAllLivenessProbePostsPeriodicallyDuringSteadyHit() {
        // Probe arithmetic: never posted -> not due; due exactly at the interval.
        assertFalse(HudCacheController.preAllProbeDue(0L, 123L));
        assertFalse(HudCacheController.preAllProbeDue(
                1_000_000L, 1_000_000L + 499_999_999L));
        assertTrue(HudCacheController.preAllProbeDue(
                1_000_000L, 1_000_000L + HudCacheController.PRE_ALL_CAPTURE_INTERVAL_NANOS));

        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // A rebuild capture posts Pre(ALL); entering HIT right after still skips.
        bridge.rebuilding = true;
        bridge.presentable = true;
        controller.beforePreAll();
        assertEquals(1, bridge.preAllCaptures);
        controller.afterPreAll();
        bridge.rebuilding = false;
        bridge.canSkip = true;
        assertTrue(controller.shouldSkipPreAll(),
                "HIT frame inside the probe interval must still skip Pre(ALL)");
        assertEquals(1, bridge.preAllSkips);

        // Once the interval has elapsed since the last post, the HIT frame must
        // not skip: the probe post lets a mod that only now starts cancelling
        // Pre(ALL) be observed (bounded at about 500 ms instead of unbounded).
        controller.setLastPreAllPostNanosForTest(
                System.nanoTime() - HudCacheController.PRE_ALL_CAPTURE_INTERVAL_NANOS - 1L);
        assertFalse(controller.shouldSkipPreAll(),
                "HIT frame past the probe interval must post Pre(ALL) as a liveness probe");
        assertEquals(1, bridge.preAllSkips, "a probe frame must not count as a skip");

        // The probe post itself re-arms the interval: the next HIT frame skips again.
        controller.beforePreAll();
        assertEquals(1, bridge.preAllLiveDraws, "a probe post on a HIT frame draws live");
        controller.afterPreAll();
        assertTrue(controller.shouldSkipPreAll(),
                "the probe post must re-arm the interval before skipping resumes");
    }

    @Test
    void preAllAbortSuppressesSkipOnNextFrameUntilUnaborted() {
        RecordingBridge bridge = new RecordingBridge();
        HudCacheController controller = new HudCacheController(bridge);
        controller.setActiveForTest(true);

        // Frame 1: another mod cancels Pre(ALL) (whole-HUD-hide).
        RenderGameOverlayEvent.Pre cancelled = pre(ElementType.ALL);
        cancelled.setCanceled(true);
        controller.onOverlayPreAllCancelled(cancelled);
        controller.frameEnd(10L);
        assertEquals(1, bridge.abandons);

        // Frame 2: even on a HIT frame, shouldSkipPreAll must stay false so the
        // hiding mod gets to run Pre(ALL) again without 10Hz latency.
        controller.setActiveForTest(true);
        bridge.canSkip = true;
        assertFalse(controller.shouldSkipPreAll(),
                "previous-frame Pre(ALL) abort must suppress skipping on the next frame");

        // Frame 2 finishes without abort -> Frame 3 resumes skipping.
        controller.frameEnd(10L);
        controller.setActiveForTest(true);
        assertTrue(controller.shouldSkipPreAll(),
                "after an unaborted frame, Pre(ALL) skipping must resume");
    }
}
