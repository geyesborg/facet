package org.soutalab.facet.forge.hud;

import net.minecraft.init.Bootstrap;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hud.HudPassPartition;

import java.lang.reflect.Proxy;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract: a status bar keeps its row whichever elements the HUD cache suppresses in the same
 * frame. Drives the production {@link HudCacheController#onOverlayPre} with a stand-in for
 * {@code GuiIngameForge}'s order and running offsets (each bar draws at the current offset, then
 * adds its rows; a cancelled bar adds nothing).
 */
class HudCacheBarOffsetContractTest {

    private static final int BASE = 39;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private int left;
    private int right;
    private int heartRows = 1;
    private boolean rebuilding;
    private boolean hit;
    private HudPassPartition.Range range;
    private final Map<ElementType, Integer> drawnAt = new EnumMap<>(ElementType.class);

    private final HudCacheController controller = new HudCacheController(bridge());

    private HudCacheController.RuntimeBridge bridge() {
        return (HudCacheController.RuntimeBridge) Proxy.newProxyInstance(
                HudCacheController.RuntimeBridge.class.getClassLoader(),
                new Class<?>[] {HudCacheController.RuntimeBridge.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "canSkipCachedElements": return this.hit;
                        case "rebuilding": return this.rebuilding;
                        case "currentPassRange": return this.range;
                        case "presentable":
                        case "compositeWired": return true;
                        case "leftBarOffset": return this.left;
                        case "rightBarOffset": return this.right;
                        case "advanceBarOffsets":
                            this.left += (Integer) args[0];
                            this.right += (Integer) args[1];
                            return null;
                        default:
                            Class<?> type = method.getReturnType();
                            return type == boolean.class ? (Object) false : type == long.class ? (Object) 0L : null;
                    }
                });
    }

    private boolean pre(ElementType type) {
        RenderGameOverlayEvent.Pre event = new RenderGameOverlayEvent.Pre(
                new RenderGameOverlayEvent(0.0f, null), type) {
            // Forge's class transformer answers this in the game; tests run without it.
            @Override
            public boolean isCancelable() {
                return true;
            }
        };
        this.controller.onOverlayPre(event);
        return event.isCanceled();
    }

    private void leftBar(ElementType type, int rows) {
        if (!pre(type)) {
            this.drawnAt.put(type, this.left);
            this.left += rows * 10;
        }
    }

    private void rightBar(ElementType type) {
        if (!pre(type)) {
            this.drawnAt.put(type, this.right);
            this.right += 10;
        }
    }

    /** One overlay frame in Forge's order; a null range is a frame that captures nothing. */
    private void frame(HudPassPartition.Range pass, boolean hitFrame) {
        this.range = pass;
        this.rebuilding = pass != null;
        this.hit = hitFrame;
        this.left = BASE;
        this.right = BASE;
        this.drawnAt.clear();
        this.controller.setActiveForTest(true);
        pre(ElementType.HOTBAR);
        leftBar(ElementType.HEALTH, this.heartRows);
        leftBar(ElementType.ARMOR, 1);
        rightBar(ElementType.FOOD);
        rightBar(ElementType.AIR);
        pre(ElementType.EXPERIENCE);
        this.controller.shouldSkipPostAll();
        this.controller.frameEnd(1L);
    }

    @Test
    void armourKeepsItsRowWhenTheHeartsAreInAnotherPass() {
        frame(null, false);
        assertEquals(BASE + 10, this.drawnAt.get(ElementType.ARMOR));

        frame(new HudPassPartition.Range(2, 3), false);

        assertEquals(Map.of(ElementType.ARMOR, BASE + 10), this.drawnAt);
    }

    @Test
    void airKeepsItsRowWhenTheFoodIsInAnotherPass() {
        frame(null, false);

        frame(new HudPassPartition.Range(4, 6), false);

        assertEquals(BASE + 10, this.drawnAt.get(ElementType.AIR));
    }

    @Test
    void aSecondHeartRowMovesTheArmourInTheSameCycle() {
        frame(null, false);
        this.heartRows = 2;

        frame(new HudPassPartition.Range(1, 2), false);
        frame(new HudPassPartition.Range(2, 3), false);

        assertEquals(BASE + 20, this.drawnAt.get(ElementType.ARMOR));
    }

    @Test
    void offsetsAdvanceFullyOnAFrameThatSkipsEveryElement() {
        frame(null, false);

        frame(null, true);

        assertEquals(Map.of(), this.drawnAt);
        assertEquals(BASE + 20, this.left);
        assertEquals(BASE + 20, this.right);
    }

    @Test
    void aFrameCutShortDoesNotFileAWrongAmount() {
        frame(null, false);
        // Hearts start drawing, then the overlay throws before they add their row.
        this.left = BASE;
        this.controller.setActiveForTest(true);
        this.rebuilding = false;
        this.hit = false;
        pre(ElementType.HEALTH);
        this.controller.frameEnd(1L);

        frame(new HudPassPartition.Range(2, 3), false);

        assertEquals(BASE + 10, this.drawnAt.get(ElementType.ARMOR));
    }
}
