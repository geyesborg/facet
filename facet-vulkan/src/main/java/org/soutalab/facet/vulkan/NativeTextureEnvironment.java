package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/** Render-thread texture environment owned by Vulkan; the raw GL adapter only forwards setters and queries. */
public final class NativeTextureEnvironment {
    public static final int TARGET = 0x2300, MODE = 0x2200, COLOR = 0x2201;
    public static final int RGB = 0x8571, ALPHA = 0x8572, COMBINE = 0x8570;
    public static final int MODULATE = 0x2100, INTERPOLATE = 0x8575, REPLACE = 0x1E01;
    public static final int SOURCE0_RGB = 0x8580, OPERAND0_RGB = 0x8590;
    public static final int CONSTANT = 0x8576, SRC_COLOR = 0x0300;
    /** Texture units this store holds, matching the binding ledger's count. */
    public static final int UNITS = 32;
    private static final NativeTextureEnvironment CURRENT = new NativeTextureEnvironment(
            NativeTextureBindings.current(), NativeRasterState.current());
    private final NativeTextureBindings bindings;
    private final NativeRasterState boundaries;
    /** Per unit, pname -> value; absent answers {@link #UNSET}. Primitive keys: read per batch, boxing was 1.6% of allocation. */
    private final Int2IntOpenHashMap[] parameters;
    private static final int UNSET = Integer.MIN_VALUE;
    private final float[][] colors = new float[UNITS][4];
    private boolean snapshotValid;
    private float[] snapshot;
    /**
     * Bumped by every parameter or colour that actually changed, on any unit and for any pname.
     * <p>
     * The model replay path's state signature reads unit 0's {@code MODE} and {@code RGB}, and its record carries
     * {@link #combinedColor()}, which reads the combine mode of every unit. Comparing those five numbers per replay is a
     * pair of map lookups; this number says the same thing in one read, provided every mutator moves it. Deliberately
     * coarse: a change to a unit or pname nothing reads costs a miss, never a wrong draw.
     */
    private long version;
    private int unit0Mode = MODULATE;
    private int unit0Rgb = MODULATE;

    @SuppressWarnings("unchecked")
    public NativeTextureEnvironment(NativeTextureBindings bindings, NativeRasterState boundaries) {
        this.bindings = bindings;
        this.boundaries = boundaries;
        this.parameters = new Int2IntOpenHashMap[UNITS];
        for (int i = 0; i < this.parameters.length; i++) {
            this.parameters[i] = new Int2IntOpenHashMap();
            this.parameters[i].defaultReturnValue(UNSET);
        }
    }
    public static NativeTextureEnvironment current() { return CURRENT; }

    /**
     * The unit the game selected last. In single-table mode {@code GlStateManager.setActiveTexture} moves only the
     * table's unit and the bindings follow at the next Lane 3 entry, so a texture-env write between the two filed
     * under the previous unit: the hurt overlay's three units collapsed onto unit 0 and the last one erased it.
     */
    private int activeUnit() {
        return this == CURRENT && RenderStateTable.SINGLE_TABLE
                ? RenderStateTable.current().activeTextureUnit() : this.bindings.activeUnit();
    }

    /** {@return the version of every parameter and colour this environment holds}; see {@link #version}. */
    public long version() {
        return this.version;
    }

    public int unitParameter(int unit, int pname) {
        if (unit == 0) {
            if (pname == MODE) return this.unit0Mode;
            if (pname == RGB) return this.unit0Rgb;
        }
        int value = this.parameters[unit].get(pname);
        if (value != UNSET) return value;
        if (pname == MODE || pname == RGB || pname == ALPHA) return MODULATE;
        if (pname == SOURCE0_RGB || pname == 0x8588) return 0x1702; // TEXTURE
        if (pname == OPERAND0_RGB) return SRC_COLOR;
        return 0;
    }
    public int activeParameter(int target, int pname) {
        return target == TARGET ? unitParameter(activeUnit(), pname) : 0;
    }
    public void parameter(int target, int pname, int value) {
        parameter(activeUnit(), target, pname, value);
    }
    /** Unit-explicit form for writers whose active unit is not the bindings unit (the GLSM stub). */
    public void parameter(int unit, int target, int pname, int value) {
        if (target != TARGET || unit < 0 || unit >= this.parameters.length) return;
        if (unitParameter(unit, pname) == value) return;
        this.boundaries.flushBeforeChange();
        this.parameters[unit].put(pname, value);
        if (unit == 0) {
            if (pname == MODE) this.unit0Mode = value;
            else if (pname == RGB) this.unit0Rgb = value;
        }
        this.snapshotValid = false;
        this.version++;
    }
    public void color(int target, int pname, float r, float g, float b, float a) {
        color(activeUnit(), target, pname, r, g, b, a);
    }
    /** Unit-explicit form for writers whose active unit is not the bindings unit (the GLSM stub). */
    public void color(int unit, int target, int pname, float r, float g, float b, float a) {
        if (target != TARGET || pname != COLOR || unit < 0 || unit >= this.colors.length) return;
        float[] old = this.colors[unit];
        if (old[0] == r && old[1] == g && old[2] == b && old[3] == a) return;
        this.boundaries.flushBeforeChange();
        old[0] = r; old[1] = g; old[2] = b; old[3] = a;
        this.snapshotValid = false;
        this.version++;
    }
    public float colorComponent(int component) { return this.colors[activeUnit()][component]; }
    /** Per-unit colour component for readers whose active unit is not the store's (the GLSM seed). */
    public float unitColorComponent(int unit, int component) { return this.colors[unit][component]; }

    /** Immutable until the next state mutation; queued draws may retain the previous snapshot through completion. */
    public float[] combinedColor() {
        if (this.snapshotValid) return this.snapshot;
        this.snapshot = null;
        for (int unit = 0; unit < 4; unit++) {
            if (unitParameter(unit, MODE) != COMBINE) continue;
            int rgb = unitParameter(unit, RGB);
            boolean replace = rgb == REPLACE && unitParameter(unit, SOURCE0_RGB) == CONSTANT
                    && unitParameter(unit, OPERAND0_RGB) == SRC_COLOR;
            if (rgb == INTERPOLATE || replace) {
                float[] c = this.colors[unit];
                this.snapshot = new float[] {c[0], c[1], c[2], replace ? 1.0F : c[3]};
                break;
            }
        }
        this.snapshotValid = true;
        return this.snapshot;
    }
}
