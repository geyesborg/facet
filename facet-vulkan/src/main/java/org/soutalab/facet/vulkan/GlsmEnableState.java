package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * GLSM stage 3, GAP-ST-1: the single owner of the guest's capability enable/disable record.
 * <p>
 * Mirrors the stub's flat-array shape exactly (GlsmFrontend: enables byte[0x10000] plus
 * capabilityObserved boolean[0x10000]): capability constants are dense and bounded well under
 * 0x10000, an index of 0 means "never set" which GL reads as disabled, and the observed bit
 * distinguishes an observed disable from an untouched provider default - a native replacement
 * that bypasses callbacks must never erase state captured through Minecraft's API.
 * <p>
 * This owner is the landing target for SEM_ENABLE / SEM_DISABLE / SEM_IS_ENABLED and for the
 * GlStateManagerMixin mirror; the stub keeps its own copy until the merge phase re-points those
 * routes here (stage-3 alpha discipline: owners land first, rewiring is the merge phase's job).
 */
public final class GlsmEnableState {
    private static final int FLAT_MAP_SIZE = 0x10000;
    private static final GlsmEnableState CURRENT = new GlsmEnableState();

    public static GlsmEnableState current() { return CURRENT; }

    private final byte[] enables = new byte[FLAT_MAP_SIZE];
    private final boolean[] capabilityObserved = new boolean[FLAT_MAP_SIZE];
    // Indexed enables (glEnablei/glDisablei, q-1164): the scalar record above is the
    // index-0 seat; indexedDefault is the broadcast value a scalar glEnable/glDisable
    // leaves for every other index, and the two override maps hold per-index exceptions
    // recorded after it. Without the separate default, glDisablei(cap, 0) after a scalar
    // enable would silently turn every other index off too.
    private final boolean[] indexedDefault = new boolean[FLAT_MAP_SIZE];
    private final Int2ObjectOpenHashMap<IntOpenHashSet> indexedEnabled = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<IntOpenHashSet> indexedDisabled = new Int2ObjectOpenHashMap<>();
    private long version;

    private GlsmEnableState() {
    }

    /** Records one enable/disable; out-of-range capabilities are counted, never stored. */
    public void set(int capability, boolean enabled) {
        if (capability < 0 || capability >= FLAT_MAP_SIZE) return;
        byte value = enabled ? (byte) 1 : (byte) 0;
        if (this.enables[capability] != value) {
            this.enables[capability] = value;
            this.version++;
        }
        this.capabilityObserved[capability] = true;
        // A scalar enable/disable broadcasts to all indices (GL semantics): it resets
        // the indexed default and drops per-index exceptions recorded before it.
        if (this.indexedDefault[capability] != enabled) {
            this.indexedDefault[capability] = enabled;
            this.version++;
        }
        // With no exception recorded for any capability (the usual case: glEnablei is
        // rare) there is nothing to drop, so skip probing the two maps.
        if (this.indexedEnabled.isEmpty() && this.indexedDisabled.isEmpty()) return;
        IntOpenHashSet on = this.indexedEnabled.remove(capability);
        IntOpenHashSet off = this.indexedDisabled.remove(capability);
        if ((on != null && !on.isEmpty()) || (off != null && !off.isEmpty())) this.version++;
    }

    private static IntOpenHashSet getOrCreateSet(Int2ObjectOpenHashMap<IntOpenHashSet> map, int capability) {
        IntOpenHashSet set = map.get(capability);
        if (set == null) {
            set = new IntOpenHashSet();
            map.put(capability, set);
        }
        return set;
    }

    /** Records one indexed enable/disable; index 0 also moves the scalar (index-0) seat. */
    public void setIndexed(int capability, int index, boolean enabled) {
        if (capability < 0 || capability >= FLAT_MAP_SIZE || index < 0) return;
        IntOpenHashSet on = getOrCreateSet(this.indexedEnabled, capability);
        IntOpenHashSet off = getOrCreateSet(this.indexedDisabled, capability);
        boolean changed = enabled ? (on.add(index) | off.remove(index)) : (off.add(index) | on.remove(index));
        if (changed) this.version++;
        this.capabilityObserved[capability] = true;
        if (index == 0) {
            byte value = enabled ? (byte) 1 : (byte) 0;
            if (this.enables[capability] != value) {
                this.enables[capability] = value;
                this.version++;
            }
        }
    }

    /** Whether an indexed capability is enabled: per-index exception, else the scalar broadcast. */
    public boolean enabledIndexed(int capability, int index) {
        if (capability < 0 || capability >= FLAT_MAP_SIZE || index < 0) return false;
        if (index == 0) return enabled(capability);
        IntOpenHashSet on = this.indexedEnabled.get(capability);
        if (on != null && on.contains(index)) return true;
        IntOpenHashSet off = this.indexedDisabled.get(capability);
        if (off != null && off.contains(index)) return false;
        return this.indexedDefault[capability];
    }

    public boolean enabled(int capability) {
        return capability >= 0 && capability < FLAT_MAP_SIZE && this.enables[capability] != 0;
    }

    /** Whether any route has ever recorded this capability (vs. an untouched default). */
    public boolean observed(int capability) {
        return capability >= 0 && capability < FLAT_MAP_SIZE && this.capabilityObserved[capability];
    }

    /** Bumped only when a stored value actually changes; the replay key folds this in. */
    public long version() { return this.version; }
}
