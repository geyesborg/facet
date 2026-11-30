package org.soutalab.celtium.vulkan;

import java.util.function.Consumer;

import org.soutalab.celtium.core.DebugProps;

/**
 * R-161 B2 discrimination ring (off unless {@code -Dceltium.debug.portalRing=1}): watches the one
 * atlas cell the portal freeze turns on - the portal sprite's frame rect (336,32,16,16) in the
 * block atlas - at the three seats whose agreement the healthy run keeps and the expressing run
 * breaks, and prints a {@code CELTIUM_PORTAL_RING} line only when the watched tuple changes (plus
 * a periodic snapshot, so a healthy run's continuity is itself recorded rather than inferred from
 * silence).
 *
 * <p>The two candidates left by PORTAL-B2-SEAT-HUNT-2026-11-30 §4 read off the lines directly:
 *
 * <ul>
 * <li><b>Candidate 1</b> - {@code announceAnimatedUpload} re-reads the GL name from the active
 * unit's binding on every upload and never checks it against the name the batch opened with. The
 * ANN line's {@code bound} leaves the atlas id while the REF line's held/entry pair stays agreed:
 * the moment it leaves is in the log, and the first mismatch also dumps the binding-writer ring
 * (BIND lines) so the writer that moved the binding is named.
 * <li><b>Candidate 2</b> - the refresh side's held image survives a map exit the notification
 * path never hears about, so it stays un-retired while the registry's entry for the same name
 * becomes a new instance. The REF line's {@code held} and {@code entry} serials separate while
 * {@code bound} stays on the atlas id.
 * </ul>
 *
 * <p>The DESC line is the third side of the same comparison: the instance and view the terrain
 * pass is actually handed, against the registry entry at the same moment. Copy, submission and
 * presentation all act on the image these name, so a DESC tuple that agrees with REF while ANN
 * disagrees is the B2 shape; a DESC tuple that itself separates reopens the descriptor side.
 *
 * <p>Identity is the mirror's construction serial (item 529, instrument I1), never the GL name or
 * the VkImage handle: names are reused and handles are recycled, the serial is neither.
 */
public final class PortalRingTrace {

    public static final boolean ENABLED = DebugProps.bool("celtium.debug.portalRing");

    /** The portal sprite's frame rect in the block atlas: poison cell (21,2) at 16 px cells. */
    static final int PORTAL_X = 336;
    static final int PORTAL_Y = 32;
    static final int PORTAL_W = 16;
    static final int PORTAL_H = 16;

    /** Portal announces between forced snapshots: the healthy run's continuity proof. */
    static final int ANNOUNCE_SNAPSHOT_EVERY = 200;
    /** Refresh/descriptor calls between forced snapshots. */
    static final int SEAT_SNAPSHOT_EVERY = 400;
    /** Binding-writer events retained for the first-mismatch dump. */
    static final int BIND_RING_SIZE = 32;

    private static Consumer<String> sink = System.out::println;

    /** Test seam: the property is read once at class load, so tests arm the trace directly. */
    private static boolean testArmed;

    static boolean armed() {
        return ENABLED || testArmed;
    }

    static void setArmedForTest(boolean armed) {
        testArmed = armed;
    }

    private static long seq;
    private static long animTick;

    // Announce seat change-point state.
    private static long annCalls;
    private static int annBound = Integer.MIN_VALUE;
    private static long annSerial = Long.MIN_VALUE;
    private static int annExternal = -1;
    private static int annOk = -1;
    private static boolean annMismatchDumped;

    // Refresh seat change-point state.
    private static long refCalls;
    private static long refHeld = Long.MIN_VALUE;
    private static long refEntry = Long.MIN_VALUE;

    // Descriptor seat change-point state.
    private static long descCalls;
    private static long descHeld = Long.MIN_VALUE;
    private static long descView = Long.MIN_VALUE;
    private static long descEntry = Long.MIN_VALUE;

    // Binding-writer ring (candidate 1's first-mismatch evidence).
    private static final String[] bindRing = new String[BIND_RING_SIZE];
    private static int bindRingNext;
    private static long bindEvents;

    private PortalRingTrace() {
    }

    static void setSinkForTest(Consumer<String> replacement) {
        sink = replacement;
    }

    static synchronized void resetForTest() {
        seq = 0;
        animTick = 0;
        annCalls = 0;
        annBound = Integer.MIN_VALUE;
        annSerial = Long.MIN_VALUE;
        annExternal = -1;
        annOk = -1;
        annMismatchDumped = false;
        refCalls = 0;
        refHeld = Long.MIN_VALUE;
        refEntry = Long.MIN_VALUE;
        descCalls = 0;
        descHeld = Long.MIN_VALUE;
        descView = Long.MIN_VALUE;
        descEntry = Long.MIN_VALUE;
        java.util.Arrays.fill(bindRing, null);
        bindRingNext = 0;
        bindEvents = 0;
    }

    /** One animation pass begun: the tick axis the ANN lines are read against. */
    public static void noteAnimBatch() {
        if (!armed()) {
            return;
        }
        synchronized (PortalRingTrace.class) {
            animTick++;
        }
    }

    /**
     * The announce seat, after the registry answered: the name the upload was filed under, the
     * registry instance it resolved to at that moment, and the patch's own return value. Only the
     * portal rect is recorded; every other sprite's uploads are the atlas's ordinary traffic.
     */
    public static void announce(int bound, int activeUnit, int atlasId, VulkanGlTexture resolved,
            boolean external, boolean ok, int x, int y, int width, int height) {
        if (!armed() || x != PORTAL_X || y != PORTAL_Y || width != PORTAL_W || height != PORTAL_H) {
            return;
        }
        long serial = resolved == null ? -1L : resolved.instanceSerial();
        int ext = external ? 1 : 0;
        int okBit = ok ? 1 : 0;
        boolean mismatch = atlasId > 0 && bound != atlasId;
        String bindDump = null;
        synchronized (PortalRingTrace.class) {
            annCalls++;
            boolean changed = bound != annBound || serial != annSerial || ext != annExternal || okBit != annOk;
            boolean snapshot = annCalls % ANNOUNCE_SNAPSHOT_EVERY == 0;
            if (!changed && !snapshot) {
                return;
            }
            annBound = bound;
            annSerial = serial;
            annExternal = ext;
            annOk = okBit;
            sink.accept("[Celtium] CELTIUM_PORTAL_RING ANN seq=" + (++seq) + " tick=" + animTick
                    + " bound=" + bound + " unit=" + activeUnit + " atlas=" + atlasId
                    + " entry=" + serial + " ext=" + ext + " ok=" + okBit
                    + " snap=" + (snapshot && !changed ? 1 : 0) + " mismatch=" + (mismatch ? 1 : 0));
            if (mismatch && !annMismatchDumped) {
                annMismatchDumped = true;
                bindDump = bindRingDumpLocked();
            }
        }
        if (bindDump != null) {
            sink.accept(bindDump);
        }
    }

    /**
     * The refresh seat, once per frame: the image the terrain side holds for the atlas name and
     * the registry's entry for the same name, read at the same moment. Agreement is the healthy
     * shape; the pair separating while the name stands is candidate 2's signature.
     */
    public static void refresh(int atlasId, VulkanGlTexture held, VulkanGlTexture entry) {
        if (!armed() || atlasId <= 0) {
            return;
        }
        long heldSerial = held == null ? -1L : held.instanceSerial();
        long entrySerial = entry == null ? -1L : entry.instanceSerial();
        synchronized (PortalRingTrace.class) {
            refCalls++;
            boolean changed = heldSerial != refHeld || entrySerial != refEntry;
            boolean snapshot = refCalls % SEAT_SNAPSHOT_EVERY == 0;
            if (!changed && !snapshot) {
                return;
            }
            refHeld = heldSerial;
            refEntry = entrySerial;
            sink.accept("[Celtium] CELTIUM_PORTAL_RING REF seq=" + (++seq) + " tick=" + animTick
                    + " atlas=" + atlasId + " held=" + heldSerial + " entry=" + entrySerial
                    + " match=" + (held != null && held == entry ? 1 : 0)
                    + " snap=" + (snapshot && !changed ? 1 : 0));
        }
    }

    /**
     * The descriptor seat: the atlas instance and view the terrain pass is handed for this frame,
     * against the registry entry at the same moment - the copy/submit/present side of the triple.
     */
    public static void descriptor(long frameId, VulkanGlTexture held, long view, VulkanGlTexture entry) {
        if (!armed()) {
            return;
        }
        long heldSerial = held == null ? -1L : held.instanceSerial();
        long entrySerial = entry == null ? -1L : entry.instanceSerial();
        synchronized (PortalRingTrace.class) {
            descCalls++;
            boolean changed = heldSerial != descHeld || view != descView || entrySerial != descEntry;
            boolean snapshot = descCalls % SEAT_SNAPSHOT_EVERY == 0;
            if (!changed && !snapshot) {
                return;
            }
            descHeld = heldSerial;
            descView = view;
            descEntry = entrySerial;
            sink.accept("[Celtium] CELTIUM_PORTAL_RING DESC seq=" + (++seq) + " frame=" + frameId
                    + " held=" + heldSerial + " view=" + view + " entry=" + entrySerial
                    + " snap=" + (snapshot && !changed ? 1 : 0));
        }
    }

    /**
     * One binding-ledger event, kept in the small ring the first announce mismatch dumps: which
     * unit's 2D binding changed (or which unit became active, or which bound name was deleted),
     * from what to what, and the first caller outside the ledger itself.
     */
    public static void noteBinding(String event) {
        if (!armed()) {
            return;
        }
        String caller = "";
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        for (int i = 2; i < stack.length; i++) {
            String className = stack[i].getClassName();
            if (!className.equals(NativeTextureBindings.class.getName())
                    && !className.equals(PortalRingTrace.class.getName())) {
                caller = className.replaceAll(".*\\.", "") + "." + stack[i].getMethodName();
                break;
            }
        }
        synchronized (PortalRingTrace.class) {
            bindEvents++;
            bindRing[bindRingNext] = "tick=" + animTick + " " + event + " by=" + caller;
            bindRingNext = (bindRingNext + 1) % BIND_RING_SIZE;
        }
    }

    private static String bindRingDumpLocked() {
        StringBuilder out = new StringBuilder("[Celtium] CELTIUM_PORTAL_RING BINDTRACE events=" + bindEvents);
        for (int i = 0; i < BIND_RING_SIZE; i++) {
            String event = bindRing[(bindRingNext + i) % BIND_RING_SIZE];
            if (event != null) {
                out.append("\n[Celtium] CELTIUM_PORTAL_RING BIND ").append(event);
            }
        }
        return out.toString();
    }
}
