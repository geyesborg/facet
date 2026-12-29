package org.soutalab.facet.impl.render.terrain.sprite;

/**
 * The activity deadline behind {@code celeritas$markActive} /
 * {@code celeritas$shouldUpdate} (issue #3366 slice 1).
 *
 * <p>Sprite activity used to be a consume-once boolean: the first animation
 * pass cleared it. The visible-only gate runs once per client tick, so below
 * 20 fps one render frame runs several catch-up ticks back to back, and a
 * sprite marked once by a draw-side seat (item replay, GUI-bake HIT,
 * {@code getMinU}/{@code getInterpolatedU}) ticked on the first of those
 * passes and stayed consumed for the rest - animating once per frame instead
 * of once per tick while terrain sprites beside it, re-fed at the head of
 * every pass, ticked fully.
 *
 * <p>Marking now stamps a deadline {@link #WINDOW_PASSES} passes ahead and
 * asking no longer clears anything, so one mark covers every catch-up tick
 * in the window. The pass counter advances once per block-atlas animation
 * pass, gate on or off, so expiry is real time even while the gate is off.
 * Sprites on non-block atlases stamp against the block-atlas counter; that
 * approximation is bounded by the window and stated here rather than hidden.
 *
 * <p>The tail cost is bounded: a sprite drawn once keeps ticking for up to
 * {@link #WINDOW_PASSES} passes after its last mark, then stops; a frame
 * patch only uploads when the frame actually changes. Marking is one int
 * write where a boolean write already happened - no registry, identity map,
 * expiry sweep, or allocation on any marking seat.
 *
 * <p>Threading: the counter is advanced on the render thread only. Marking
 * seats include build-time UV queries, so the counter is volatile and a
 * stamp is a single int read; a racing stamp lands within a pass of the
 * render-thread value, which the window absorbs.
 */
public final class SpriteActivityWindow {

    /** One second of client ticks: covers catch-up down to 1 fps. */
    public static final int WINDOW_PASSES = 20;

    private static volatile int currentPass;

    private SpriteActivityWindow() {
    }

    /** The deadline a mark made now carries. */
    public static int stamp() {
        return currentPass + WINDOW_PASSES;
    }

    /** A deadline that is already expired: the unmarked sprite's state. */
    public static int expiredDeadline() {
        return currentPass - 1;
    }

    /**
     * Whether a sprite carrying {@code deadline} ticks on the current pass.
     * Subtraction keeps the comparison correct across counter wraparound for
     * any deadline stamped within half the int range of the current pass.
     */
    public static boolean isActive(int deadline) {
        return deadline - currentPass >= 0;
    }

    /** Advance one animation pass. Render thread only, once per block-atlas pass. */
    public static void advancePass() {
        currentPass++;
    }
}
