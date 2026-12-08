package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * The GUI texture-routing trace built for the final-form jar's HUD defect (FF-FINAL-JAR
 * section 12): in single-table mode the crosshair renders as a noise square and the hotbar
 * as an untextured white band while the terrain is correct, and two mechanism hypotheses
 * (the household adoption's unit move, the register's stale bound name) were each landed
 * and each refuted by the presentation battery. What was missing was not another hypothesis
 * but the ordered record of the GUI pass itself: every texture bind and unit selection that
 * reaches the state stores while {@code GuiIngameForge.renderGameOverlay} runs, interleaved
 * with the texture each immediate group closes with, so the ON and OFF runs of the same jar
 * line can be diffed at the first event that separates them.
 * <p>
 * The window is the overlay call itself (the {@code GuiIngameMixin} HEAD/RETURN seats):
 * events are recorded only inside it, into a per-window list that is printed whole at the
 * window's end for a bounded number of windows (a configurable number of early windows is
 * skipped first, so the dump lands on a settled in-world frame rather than the loading
 * transient). Each window's dump opens with a snapshot of every store the funnel can read -
 * the table's active unit and per-unit names, the mirror's unit and register name, the
 * native registry's unit and per-unit names - so a divergence that was committed before the
 * window opened is visible as a snapshot difference even when no in-window event is wrong.
 * <p>
 * Seats: the GlStateManager mixin's bind and unit-selection heads (the manager route, with
 * the pre-write store state and a short caller), the raw route's bind and unit crossings in
 * {@code DirectGlCaptureEntry}, the funnel's own bind and unit setters in
 * {@code Lane2ImmediateState}, the two group-close seats the draw census uses (accept
 * path and queueing path), which carry the group's resolved texture beside the funnel's
 * unit-0 and unit-1 names at close time, the accept path's own texture decision (the name
 * on entry, the white-substitution branch and the stand-in ids), and the single table's
 * texture-enabled flag changes. The first trace pair (section 12) showed the groups
 * stamping a constant stand-in id while the funnel's bound name tracked the game's binds,
 * which is what the accept and flag seats were added to name; the second pair showed the
 * flag already false at the window's open, so the flag's transitions are also kept in a
 * small always-on ring (setter and household-adoption writers alike) whose tail opens
 * each window dump and names the last writer before the window.
 * <p>
 * Switches are probes tokens inside {@code -Dfacet.debug.probes} (the direct-property
 * ceiling contract keeps new diagnostic flags on the probes channel):
 * {@code facet.debug.guiTexTrace=true} (default off),
 * {@code facet.debug.guiTexTraceSkip=<n>} windows skipped before the first dump
 * (default 2), {@code facet.debug.guiTexTraceWindows=<n>} windows dumped (default 2).
 * At most {@value #MAX_EVENTS} events are kept per window; an overflow is counted on the
 * dump's closing line, never silent. While disabled, the only cost at every seat is one
 * read of the static-final {@link #ENABLED}.
 */
public final class GuiTexTrace {

    /** The gate: one static-final boolean read per seat while off. */
    public static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.guiTexTrace");

    /** Windows allowed to pass before the first dump (the loading transient is not the HUD's steady state). */
    private static final int SKIP_WINDOWS =
            org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.debug.guiTexTraceSkip", 2);

    /** Windows dumped in full; the GUI sequence is frame-invariant, so a settled pair is the whole sample. */
    private static final int MAX_WINDOWS =
            org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.debug.guiTexTraceWindows", 2);

    /** Most events kept per window; overflow is counted on the closing line. */
    private static final int MAX_EVENTS = 8192;

    /** Caller frames kept on a manager-route bind, after the plumbing is trimmed. */
    private static final int CALLER_FRAMES = 4;

    private static boolean inWindow;
    private static int windowsSeen;
    private static int windowsDumped;
    private static int summariesPrinted;
    private static int eventCount;
    private static final java.util.ArrayList<String> EVENTS = new java.util.ArrayList<>(1024);

    private GuiTexTrace() {
    }

    // -- the window ---------------------------------------------------------------------------

    /** Opens one overlay window: clears the event list and records the stores' snapshot. */
    public static void windowBegin() {
        if (inWindow) {
            return;
        }
        inWindow = true;
        windowsSeen++;
        EVENTS.clear();
        eventCount = 0;
        recordFlagRing();
        record("SNAP " + snapshot());
    }

    /**
     * Closes the window and prints it when it falls in the dump range: the first
     * {@link #SKIP_WINDOWS} windows are the loading transient, and at most
     * {@link #MAX_WINDOWS} full dumps are taken. A bounded summary line is printed for the
     * first few windows regardless, so a leg can tell the windows fired at all.
     */
    public static void windowEnd() {
        if (!inWindow) {
            return;
        }
        inWindow = false;
        boolean dump = windowsSeen > SKIP_WINDOWS && windowsDumped < MAX_WINDOWS && eventCount > 0;
        if (summariesPrinted < 5 || dump) {
            summariesPrinted++;
            System.out.println("[Facet] FACET_GUI_TEX_TRACE_WINDOW idx=" + windowsSeen
                    + " events=" + eventCount + " dumped=" + dump);
        }
        if (!dump) {
            return;
        }
        windowsDumped++;
        System.out.println("[Facet] FACET_GUI_TEX_TRACE_BEGIN window=" + windowsSeen
                + " singleTable=" + RenderStateTable.SINGLE_TABLE);
        for (String event : EVENTS) {
            System.out.println("[Facet] FACET_GUI_TEX_TRACE " + event);
        }
        System.out.println("[Facet] FACET_GUI_TEX_TRACE_END window=" + windowsSeen
                + " events=" + eventCount + " kept=" + EVENTS.size()
                + " truncated=" + (eventCount - EVENTS.size()));
    }

    /** Every store the funnel can read, on one line: table, mirror/register, native registry. */
    private static String snapshot() {
        StringBuilder line = new StringBuilder(192);
        try {
            RenderStateTable table = RenderStateTable.current();
            line.append("tableTex2d=").append(table.texture2dEnabled())
                    .append(" tableUnit=").append(table.activeTextureUnit()).append(" tableSlots=[");
            for (int unit = 0; unit < 4; unit++) {
                if (unit > 0) {
                    line.append(',');
                }
                line.append(table.boundTextureId(unit));
            }
            line.append(']');
        } catch (Throwable ignored) {
            line.append("table=?");
        }
        try {
            Lane2StateMirror mirror = Lane2StateMirror.current();
            line.append(" mirrorUnit=").append(mirror.activeTextureUnit())
                    .append(" regBound=").append(mirror.register().boundTextureId());
        } catch (Throwable ignored) {
            line.append(" mirror=?");
        }
        try {
            NativeTextureBindings bindings = NativeTextureBindings.current();
            line.append(" regUnit=").append(bindings.activeUnit()).append(" regSlots=[");
            for (int unit = 0; unit < 4; unit++) {
                if (unit > 0) {
                    line.append(',');
                }
                line.append(bindings.texture2d(unit));
            }
            line.append(']');
        } catch (Throwable ignored) {
            line.append(" registry=?");
        }
        return line.toString();
    }

    private static void record(String event) {
        eventCount++;
        if (EVENTS.size() < MAX_EVENTS) {
            EVENTS.add(event);
        }
    }

    // -- seats ----------------------------------------------------------------------------------

    /**
     * The manager route's bind, at the mixin head before any store is written: the bound
     * name, the unit each store is about to file it under, the name each store's active slot
     * currently holds, and the caller above the manager.
     */
    public static void gsmBind(int glTextureId) {
        if (!inWindow) {
            return;
        }
        try {
            RenderStateTable table = RenderStateTable.current();
            NativeTextureBindings bindings = NativeTextureBindings.current();
            int tableUnit = table.activeTextureUnit();
            int regUnit = bindings.activeUnit();
            record("GSM_BIND id=" + glTextureId
                    + " tableUnit=" + tableUnit + " tableSlot=" + table.boundTextureId(tableUnit)
                    + " regUnit=" + regUnit + " regSlot=" + bindings.texture2d(regUnit)
                    + " caller=" + caller());
        } catch (Throwable ignored) {
            // A trace must never become a rendering failure.
        }
    }

    /** The manager route's unit selection, at the mixin head. */
    public static void gsmUnit(int unit) {
        if (!inWindow) {
            return;
        }
        try {
            record("GSM_UNIT unit=" + unit
                    + " tableUnit=" + RenderStateTable.current().activeTextureUnit()
                    + " regUnit=" + NativeTextureBindings.current().activeUnit()
                    + " caller=" + caller());
        } catch (Throwable ignored) {
        }
    }

    /** The raw route's bind crossing (GL_TEXTURE_2D only; other targets carry no funnel name). */
    public static void rawBind(int target, int texture) {
        if (!inWindow || target != 0x0DE1) {
            return;
        }
        try {
            record("RAW_BIND tex=" + texture
                    + " regUnit=" + NativeTextureBindings.current().activeUnit()
                    + " tableUnit=" + RenderStateTable.current().activeTextureUnit()
                    + " caller=" + caller());
        } catch (Throwable ignored) {
        }
    }

    /** The raw route's unit-selection crossing. */
    public static void rawUnit(int unit) {
        if (!inWindow) {
            return;
        }
        try {
            record("RAW_UNIT unit=" + unit
                    + " regUnit=" + NativeTextureBindings.current().activeUnit()
                    + " tableUnit=" + RenderStateTable.current().activeTextureUnit()
                    + " caller=" + caller());
        } catch (Throwable ignored) {
        }
    }

    /** The funnel's own bind: the unit it resolved for the name, beside the registry's unit. */
    public static void funnelBind(int glTextureId, int funnelUnit, int regUnit) {
        if (!inWindow) {
            return;
        }
        record("FUNNEL_BIND id=" + glTextureId + " funnelUnit=" + funnelUnit + " regUnit=" + regUnit);
    }

    /** The funnel's own unit selection. */
    public static void funnelUnit(int unit) {
        if (!inWindow) {
            return;
        }
        record("FUNNEL_UNIT unit=" + unit);
    }

    /**
     * The accept path's texture decision for one offered batch, read at the point the
     * recorder resolves the name it will stamp: the funnel's bound name on entry, whether
     * the white-texture substitution branch was taken, the funnel's texture-enabled answer
     * behind that branch, and the recorder's white/black stand-in ids (read from the
     * fields, never created by asking).
     */
    public static void acceptRead(int formatId, int entryBoundTexture, boolean usesWhiteTexture,
            boolean tex2dEnabled, int whiteTextureId, int blackTextureId) {
        if (!inWindow) {
            return;
        }
        record("ACCEPT fmt=" + formatId + " entryBound=" + entryBoundTexture
                + " usesWhite=" + usesWhiteTexture + " tex2dEnabled=" + tex2dEnabled
                + " whiteId=" + whiteTextureId + " blackId=" + blackTextureId);
    }

    /** A change of the single table's texture-enabled flag, with the caller above the setter. */
    public static void tex2dSet(boolean enabled) {
        if (!inWindow) {
            return;
        }
        try {
            record("TEX2D_SET enabled=" + enabled + " caller=" + caller());
        } catch (Throwable ignored) {
        }
    }

    // -- the flag-transition ring ---------------------------------------------------------------
    //
    // The second trace pair (section 12) found the table's texture-enabled flag already
    // false at the window's open, set by a writer before the window: the in-window seats
    // cannot name it, so every transition of the flag - through the table's setter or
    // through the household adoption's direct field write - is kept in a small ring with
    // its caller, and the window's dump opens with the ring's tail. Bounded and silent
    // outside the dump: while the trace is on, a transition is one string in a 16-slot
    // ring; while off, nothing here runs.

    /** Most flag transitions kept in the ring. */
    private static final int FLAG_RING = 16;

    private static final String[] FLAG_EVENTS = new String[FLAG_RING];
    private static int flagEventsWritten;

    /** Records one texture-enabled transition of the table, from any writer, at any time. */
    public static void tex2dTransition(String writer, boolean oldValue, boolean newValue) {
        try {
            String caller = flagCaller();
            synchronized (FLAG_EVENTS) {
                FLAG_EVENTS[flagEventsWritten % FLAG_RING] =
                        "#" + flagEventsWritten + " " + writer + " " + oldValue + "->" + newValue
                                + " caller=" + caller;
                flagEventsWritten++;
            }
        } catch (Throwable ignored) {
        }
    }

    /** Appends the ring's tail to the window's event list, oldest first. */
    private static void recordFlagRing() {
        synchronized (FLAG_EVENTS) {
            int count = Math.min(flagEventsWritten, FLAG_RING);
            for (int i = flagEventsWritten - count; i < flagEventsWritten; i++) {
                String event = FLAG_EVENTS[i % FLAG_RING];
                if (event != null) {
                    record("FLAG " + event);
                }
            }
        }
    }

    /**
     * The caller above a flag transition: unlike {@link #caller()} this keeps the Facet
     * frames (the mixin injector and the funnel are the distinction that matters here) and
     * trims only this trace and the table itself.
     */
    private static String flagCaller() {
        StackTraceElement[] trace = Thread.currentThread().getStackTrace();
        StringBuilder text = new StringBuilder(192);
        int kept = 0;
        for (int i = 1; i < trace.length && kept < 5; i++) {
            String className = trace[i].getClassName();
            if (className.equals("org.soutalab.facet.vulkan.GuiTexTrace")
                    || className.equals("org.soutalab.facet.vulkan.lane2.RenderStateTable")) {
                continue;
            }
            if (kept > 0) {
                text.append(';');
            }
            text.append(className).append('#').append(trace[i].getMethodName());
            kept++;
        }
        return text.length() == 0 ? "none" : text.toString();
    }

    /**
     * One closed immediate group: the texture it resolved, beside the funnel's unit-0 and
     * unit-1 names at close time and the stack captured where the group opened.
     */
    public static void group(String lane, long frameId, int texture, int drawMode, int formatId,
            int vertices, String stack, int funnelTex0, int funnelTex1) {
        if (!inWindow) {
            return;
        }
        record("GROUP lane=" + lane + " frame=" + frameId
                + " tex=" + texture + " mode=" + drawMode + " fmt=" + formatId
                + " verts=" + vertices + " funnelTex0=" + funnelTex0 + " funnelTex1=" + funnelTex1
                + " stack=" + (stack != null ? stack : caller()));
    }

    /**
     * The caller above the seat: up to {@link #CALLER_FRAMES} frames once this trace, the
     * mixin plumbing and the manager's own frames are trimmed, so the first frame names the
     * code that asked for the bind or the unit switch.
     */
    private static String caller() {
        StackTraceElement[] trace = Thread.currentThread().getStackTrace();
        StringBuilder text = new StringBuilder(160);
        int kept = 0;
        for (int i = 1; i < trace.length && kept < CALLER_FRAMES; i++) {
            String className = trace[i].getClassName();
            if (className.equals("org.soutalab.facet.vulkan.GuiTexTrace")
                    || className.equals("net.minecraft.client.renderer.GlStateManager")
                    || className.startsWith("org.soutalab.facet.forge.mixin.core.GlStateManagerMixin")
                    || className.startsWith("org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry")) {
                continue;
            }
            if (kept > 0) {
                text.append(';');
            }
            text.append(className).append('#').append(trace[i].getMethodName());
            kept++;
        }
        return text.length() == 0 ? "none" : text.toString();
    }
}
