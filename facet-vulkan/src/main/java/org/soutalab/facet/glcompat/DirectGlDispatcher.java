package org.soutalab.facet.glcompat;

import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.BackendCallCounters;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * The converter lane's front door (v0.4.0 plan section 2.3, interface 3): the GL 3.3 / FFP /
 * DisplayList state machine (the converted {@code GLStateManager} and its companions in this
 * package) sits behind this dispatcher, and the dispatcher's one contract job is the Lane 2
 * &harr; Lane 3 state exchange the plan fixes:
 * <ul>
 *   <li>when a mod's raw GL call enters the converter lane, the dispatcher syncs the
 *   {@link LightStateRegister}'s current values (matrix stack, bound texture, the fixed state
 *   key) into the converter and marks the register entered;</li>
 *   <li>when the excursion returns, the dispatcher writes the converter's resulting state back
 *   into the register and marks it dirty, because the mod may have changed GL state behind the
 *   register's back;</li>
 *   <li>Lane 2 code never calls this class or the sink - it reads the register only. That
 *   separation is what the Gate G2 source-scan contract test pins.</li>
 * </ul>
 * The register is attached once by the frame owner; until then the dispatcher still dispatches
 * (the converter keeps its own state), the exchange simply has no Lane 2 side to sync with.
 * <p>
 * Final-form Step 2 adds the single {@link RenderStateTable} to this boundary, under its probes:
 * with the parity probe on, the table adopts the household's values at entry (so the excursion's
 * starting state is the one the audit compares against) and again at exit, after
 * {@code syncToRegister} has published the excursion's outcome into the household; with the
 * single-table probe on, only the exit adoption runs - inside the excursion the converter works
 * from the register exchange as before, and the published outcome is what the table takes. The
 * converter itself is untouched: it keeps exchanging with the register, and the table follows
 * the register's published values at exactly these two points and nowhere else.
 */
public final class DirectGlDispatcher {

    private static LightStateRegister register;
    private static final ThreadLocal<Integer> LANE3_DEPTH = ThreadLocal.withInitial(() -> 0);

    private DirectGlDispatcher() {
    }

    /** Attaches the shared register (frame owner's seat; called once at renderer start). */
    public static void attachRegister(LightStateRegister shared) {
        register = shared;
    }

    /** The attached register, or {@code null} before attachment. */
    public static LightStateRegister register() {
        return register;
    }

    /**
     * Opens a converter-lane excursion: the register's values become the converter's starting
     * state, and the register is marked entered (its values are no longer stale).
     */
    public static void enterLane3() {
        int depth = LANE3_DEPTH.get();
        if (depth > 0) {
            LANE3_DEPTH.set(depth + 1);
            return;
        }
        // The 0->1 transition is one excursion (PERF-SCOUT4 V-2 census): it pairs 1:1 with the
        // register sync below, and it is counted even with no register attached - the excursion
        // exists either way. Nested entries (depth > 0) return above and never reach this line.
        BackendCallCounters.noteLane3Excursion();
        LightStateRegister current = register;
        if (current != null) {
            if (RenderStateTable.SINGLE_TABLE) {
                // The converter seeds its tracker from the household, which the
                // GlStateManager route no longer writes in single-table mode: publish the
                // table into the household first, so the excursion starts from the state
                // the game actually set. The exit adoption below brings the outcome back.
                RenderStateTable.current().syncToHousehold();
            }
            if (RenderStateTable.PARITY) {
                // The table's seed for this excursion is the household the converter is about
                // to be seeded from; taken before the sync so both start from the same values.
                RenderStateTable.current().syncFromHousehold();
            }
            DirectGlExecutor.EXECUTOR.syncFromRegister(current);
            current.markLane3Entered();
        }
        LANE3_DEPTH.set(1);
    }

    /** Whether the caller is inside a converter excursion on this thread. */
    public static boolean inLane3() {
        return LANE3_DEPTH.get() != 0;
    }

    /**
     * Closes a converter-lane excursion: the converter's resulting state is written back and
     * the register is marked dirty for its Lane 2 readers.
     */
    public static void exitLane3() {
        int depth = LANE3_DEPTH.get();
        if (depth > 1) {
            LANE3_DEPTH.set(depth - 1);
            return;
        }
        LANE3_DEPTH.remove();
        LightStateRegister current = register;
        if (current != null) {
            DirectGlExecutor.EXECUTOR.syncToRegister(current);
            current.markLane3Returned();
            if (RenderStateTable.PARITY || RenderStateTable.SINGLE_TABLE) {
                // syncToRegister has just published the excursion's outcome into the household
                // (register, raster ledger, immediate state); the table adopts that outcome, so
                // a Lane 3 write reaches the same table the GlStateManager route writes.
                RenderStateTable.current().syncFromHousehold();
            }
        }
    }
}
