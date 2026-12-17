package org.soutalab.facet.vulkan;

/**
 * GLSM stage 3, GAP-ST-5 (stage-2 design S2-3): the single owner of the viewport's three
 * representations - the raw rectangle, the packed form the group keys read, and the seen flag.
 * <p>
 * The packing is byte-identical to the stub's recordViewportPacked: x|y|w|h in four 16-bit
 * fields, and a negative or oversized rectangle is left out rather than truncated into a
 * different one. {@link #packed()} answers -1 until the first valid set, matching
 * the entrance's old viewportPacked door. The backend's currentViewportKey becomes a
 * dependent of {@link #version()} at merge time.
 */
public final class FramebufferViewportState {
    private static final FramebufferViewportState CURRENT = new FramebufferViewportState();

    public static FramebufferViewportState current() { return CURRENT; }

    private int x, y;
    private int width = 1280, height = 720;
    private long packed;
    private boolean seen;
    private long version;

    private FramebufferViewportState() {
    }

    public void set(int x, int y, int width, int height) {
        // GL: a negative width/height is INVALID_VALUE and the viewport state is unchanged.
        if (width < 0 || height < 0) return;
        if (this.x == x && this.y == y && this.width == width && this.height == height && this.seen) return;
        this.x = x; this.y = y; this.width = width; this.height = height;
        // The packed fields hold signed 16-bit x/y (the decode sign-extends) and unsigned
        // 16-bit width/height. A rectangle outside that range updates the raw fields but
        // must not leave a truncated or stale packed form marked seen (#1822): packed()
        // answers -1 and the caller falls back to querying instead.
        if (x >= Short.MIN_VALUE && x <= Short.MAX_VALUE
                && y >= Short.MIN_VALUE && y <= Short.MAX_VALUE
                && width <= 0xFFFF && height <= 0xFFFF) {
            this.packed = ((long) (x & 0xFFFF) << 48) | ((long) (y & 0xFFFF) << 32)
                    | ((long) (width & 0xFFFF) << 16) | (height & 0xFFFF);
            this.seen = true;
        } else {
            this.seen = false;
        }
        this.version++;
    }

    /** Window-creation initialisation: sets the raw rectangle only, without marking a game-set
     * viewport as seen (the stub's initializeWindowRectangles never recorded the packed form). */
    public void initialize(int x, int y, int width, int height) {
        this.x = x; this.y = y; this.width = width; this.height = height;
        this.seen = false;
        this.version++;
    }

    public int x() { return this.x; }
    public int y() { return this.y; }
    public int width() { return this.width; }
    public int height() { return this.height; }
    public boolean seen() { return this.seen; }

    /** @return the packed rectangle, or -1 when the game never set a valid one. */
    public long packed() { return this.seen ? this.packed : -1L; }

    public long version() { return this.version; }
}
