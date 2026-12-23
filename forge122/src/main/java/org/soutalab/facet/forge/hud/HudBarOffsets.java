package org.soutalab.facet.forge.hud;

import net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType;

/**
 * Keeps Forge's stacked status-bar offsets correct while the HUD cache suppresses elements.
 * <p>
 * {@code GuiIngameForge} positions the bars above the hotbar from two running offsets,
 * {@code left_height} (hearts, then armour) and {@code right_height} (food, then mount health and
 * air). Each bar adds its own rows after it draws, and a bar whose {@code Pre} is cancelled returns
 * before adding them. The cache cancels the bars outside the current pass, so an armour bar captured
 * in a later pass than the hearts would be drawn on the hearts' row.
 * <p>
 * This class measures what each drawn element added, up to the next element's {@code Pre} so rows
 * other mods add from their own listeners count too, and hands the same amount back when the element
 * is suppressed. It is plain arithmetic with no allocation per frame.
 */
final class HudBarOffsets {

    private static final int TYPES = ElementType.values().length;

    private final int[] leftAdded = new int[TYPES];
    private final int[] rightAdded = new int[TYPES];
    private int openType = -1;
    private int openLeft;
    private int openRight;

    /** An element is about to draw with the running offsets at these values. */
    void open(ElementType type, int left, int right) {
        this.openType = type.ordinal();
        this.openLeft = left;
        this.openRight = right;
    }

    /** The open element is finished; files what it added. No-op when none is open. */
    void close(int left, int right) {
        if (this.openType < 0) {
            return;
        }
        this.leftAdded[this.openType] = left - this.openLeft;
        this.rightAdded[this.openType] = right - this.openRight;
        this.openType = -1;
    }

    /** Forgets the open element without filing it: its frame was cut short. */
    void discard() {
        this.openType = -1;
    }

    /** {@return the rows {@code type} last added on the left, 0 before it ever drew}. */
    int leftAdded(ElementType type) {
        return this.leftAdded[type.ordinal()];
    }

    /** {@return the rows {@code type} last added on the right, 0 before it ever drew}. */
    int rightAdded(ElementType type) {
        return this.rightAdded[type.ordinal()];
    }
}
