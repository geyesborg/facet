package org.soutalab.facet.forge.hud;

import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link HudCacheController}'s consecutive cached-element batching on MISS frames:
 * cached elements stay redirected across element boundaries without toggling back to main on
 * every {@code Post} event, while Live elements, user-excluded elements, {@code Post(ALL)}, and
 * {@code frameEnd} strictly restore main-target recording before any non-cached draw can run.
 */
class HudCacheControllerBatchingTest {

    private static final class RecordingBridge implements HudCacheController.RuntimeBridge {
        boolean canSkip;
        boolean rebuilding;
        boolean redirectActive;
        final List<Boolean> transitions = new ArrayList<>();
        int frameEnds;
        int composites;

        @Override
        public boolean canSkipCachedElements() {
            return this.canSkip;
        }

        @Override
        public boolean rebuilding() {
            return this.rebuilding;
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
        public void compositeFrontIfReady() {
            this.composites++;
        }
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

        controller.onOverlayPost(post(ElementType.ALL));
        assertFalse(bridge.redirectActive, "Post(ALL) must restore main-target recording");
        assertEquals(List.of(true, false), bridge.transitions);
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
    void onOverlayPostRunsAtHighestPriorityBeforeModAllPostListeners() throws Exception {
        Method postMethod = HudCacheController.class.getMethod("onOverlayPost", RenderGameOverlayEvent.Post.class);
        SubscribeEvent annotation = postMethod.getAnnotation(SubscribeEvent.class);
        assertEquals(EventPriority.HIGHEST, annotation.priority(),
                "Post(ALL) must disable back-face redirect before normal-priority mod Post(ALL) listeners draw");
    }
}
