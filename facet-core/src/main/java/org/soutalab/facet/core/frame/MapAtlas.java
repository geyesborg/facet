package org.soutalab.facet.core.frame;

import java.util.Arrays;

/**
 * Aggregation seat for map textures (issue #429 section 2, q-facet-v040-1505).
 *
 * <p>Vanilla gives every map its own 128x128 dynamic texture, so a wall of
 * item-frame maps costs one texture bind and one upload stream per map. This
 * atlas packs all live maps into one fixed-grid texture: each map id owns a
 * slot until it is released, a slot's UV rect never moves while owned, and a
 * per-slot version counter tells the renderer exactly which tiles need a
 * re-upload after their map data changes. The class is device-free: pixel
 * storage and GPU upload live in the renderer seat that consumes the slot
 * and version state recorded here.
 *
 * <p>Deterministic: the lowest free slot is always handed out first, so a
 * released-and-reacquired map reuses the same slot when nothing else took it.
 */
public final class MapAtlas {
    /** Vanilla map texture edge length in pixels. */
    public static final int TILE_PIXELS = 128;

    private final int tilesPerRow;
    private final int capacity;
    private final int[] slotByFreeList;
    private int freeCount;
    /**
     * Map id to owned slot, as a primitive open-addressing table (#1822 seat 92).
     * {@code slotOf} answers on the map draw path (per map quad through the wiring's
     * UV remap), and the boxed map it replaces boxed the map id on every ask once
     * ids left the {@code Integer} cache. The table is sized once from
     * {@link #capacity} - live entries can never exceed it, so at twice the
     * capacity the load stays at or below one half and the table never grows or
     * rehashes. {@code tableSlots} holds -1 for an empty cell (owned slots are
     * never negative); deletion shifts the probe cluster back over the hole
     * instead of leaving tombstones, so churn cannot lengthen probes. facet-core
     * is JDK-only, so no fastutil table is available here.
     */
    private final int[] tableKeys;
    private final int[] tableSlots;
    private final int tableMask;
    private int liveCount;
    private final int[] versionBySlot;
    private final boolean[] dirtyBySlot;

    public MapAtlas(int tilesPerRow) {
        if (tilesPerRow <= 0) {
            throw new IllegalArgumentException("tilesPerRow must be positive: " + tilesPerRow);
        }
        this.tilesPerRow = tilesPerRow;
        this.capacity = tilesPerRow * tilesPerRow;
        this.slotByFreeList = new int[capacity];
        // Reverse fill so the lowest slot is popped first.
        for (int s = 0; s < capacity; s++) {
            slotByFreeList[s] = capacity - 1 - s;
        }
        this.freeCount = capacity;
        this.versionBySlot = new int[capacity];
        this.dirtyBySlot = new boolean[capacity];
        int tableLength = 4;
        while (tableLength < capacity * 2) {
            tableLength <<= 1;
        }
        this.tableKeys = new int[tableLength];
        this.tableSlots = new int[tableLength];
        Arrays.fill(this.tableSlots, -1);
        this.tableMask = tableLength - 1;
    }

    /** Default atlas: 16x16 tiles, a 2048x2048 texture holding 256 maps. */
    public static MapAtlas createDefault() {
        return new MapAtlas(16);
    }

    public int capacity() {
        return capacity;
    }

    public int liveCount() {
        return liveCount;
    }

    /** Home cell for a map id; the multiply spreads sequential vanilla map ids. */
    private int tableHome(int mapId) {
        int hash = mapId * 0x9E3779B1;
        hash ^= hash >>> 16;
        return hash & tableMask;
    }

    /** The slot {@code mapId} owns in the table, or -1 when it owns none. */
    private int tableGet(int mapId) {
        int cell = tableHome(mapId);
        while (tableSlots[cell] >= 0) {
            if (tableKeys[cell] == mapId) {
                return tableSlots[cell];
            }
            cell = (cell + 1) & tableMask;
        }
        return -1;
    }

    /** Records {@code mapId} as owning {@code slot}; the caller has checked it owns none. */
    private void tablePut(int mapId, int slot) {
        int cell = tableHome(mapId);
        while (tableSlots[cell] >= 0) {
            cell = (cell + 1) & tableMask;
        }
        tableKeys[cell] = mapId;
        tableSlots[cell] = slot;
        liveCount++;
    }

    /**
     * Drops {@code mapId}'s entry, returning its slot or -1. Backward-shift deletion:
     * each following entry in the probe cluster whose home is not inside the shifted
     * span moves back over the hole, so every remaining entry stays reachable from
     * its home cell and no tombstone is left behind.
     */
    private int tableRemove(int mapId) {
        int cell = tableHome(mapId);
        while (tableSlots[cell] >= 0) {
            if (tableKeys[cell] == mapId) {
                int slot = tableSlots[cell];
                int hole = cell;
                while (true) {
                    tableSlots[hole] = -1;
                    int next = hole;
                    while (true) {
                        next = (next + 1) & tableMask;
                        if (tableSlots[next] < 0) {
                            liveCount--;
                            return slot;
                        }
                        int home = tableHome(tableKeys[next]);
                        // The entry may move into the hole only when its home is not
                        // cyclically inside (hole, next]; otherwise its probe path
                        // would no longer reach it.
                        if (((next - home) & tableMask) > ((hole - home) & tableMask)) {
                            break;
                        }
                    }
                    tableKeys[hole] = tableKeys[next];
                    tableSlots[hole] = tableSlots[next];
                    hole = next;
                }
            }
            cell = (cell + 1) & tableMask;
        }
        return -1;
    }

    /** Atlas edge length in pixels. */
    public int atlasPixels() {
        return tilesPerRow * TILE_PIXELS;
    }

    /**
     * Returns the slot owned by {@code mapId}, allocating the lowest free
     * slot on first use, or -1 when the atlas is full (the caller then falls
     * back to the per-map texture path; no existing slot is evicted, so UVs
     * of live maps never move).
     */
    public int acquire(int mapId) {
        int owned = tableGet(mapId);
        if (owned >= 0) {
            return owned;
        }
        if (freeCount == 0) {
            return -1;
        }
        int slot = slotByFreeList[--freeCount];
        tablePut(mapId, slot);
        versionBySlot[slot]++;
        dirtyBySlot[slot] = true;
        return slot;
    }

    /** Releases the map's slot, or does nothing when the map owns none. */
    public void release(int mapId) {
        int slot = tableRemove(mapId);
        if (slot < 0) {
            return;
        }
        dirtyBySlot[slot] = false;
        slotByFreeList[freeCount++] = slot;
    }

    /** The slot owned by {@code mapId}, or -1 when it owns none. */
    public int slotOf(int mapId) {
        return tableGet(mapId);
    }

    /** Pixel x origin of the slot's tile inside the atlas. */
    public int slotPixelX(int slot) {
        return (slot % tilesPerRow) * TILE_PIXELS;
    }

    /** Pixel y origin of the slot's tile inside the atlas. */
    public int slotPixelY(int slot) {
        return (slot / tilesPerRow) * TILE_PIXELS;
    }

    /**
     * UV rect of the slot's tile as {u0, v0, u1, v1}, inset by half a tile
     * texel on each side so bilinear sampling at the tile edge never bleeds
     * into a neighbouring map.
     */
    public float[] slotUv(int slot) {
        return slotUvInto(slot, new float[4]);
    }

    /**
     * The {@link #slotUv} rect written into a caller-owned {@code float[4]}
     * without allocating (#1822). Every slot is rewritten on each call, so a
     * reused destination never carries stale values; the allocating form
     * above stays for callers that retain the rect.
     */
    public float[] slotUvInto(int slot, float[] out) {
        float atlas = atlasPixels();
        float inset = 0.5f / atlas;
        float u0 = slotPixelX(slot) / atlas;
        float v0 = slotPixelY(slot) / atlas;
        float u1 = (slotPixelX(slot) + TILE_PIXELS) / atlas;
        float v1 = (slotPixelY(slot) + TILE_PIXELS) / atlas;
        out[0] = u0 + inset;
        out[1] = v0 + inset;
        out[2] = u1 - inset;
        out[3] = v1 - inset;
        return out;
    }

    /** Records that the map's pixels changed and must be re-uploaded. */
    public void markDirty(int mapId) {
        int slot = slotOf(mapId);
        if (slot >= 0) {
            versionBySlot[slot]++;
            dirtyBySlot[slot] = true;
        }
    }

    /** Monotonic upload version of a slot; changes exactly when its tile does. */
    public int version(int slot) {
        return versionBySlot[slot];
    }

    public boolean isDirty(int slot) {
        return dirtyBySlot[slot];
    }

    /** Clears the dirty flag after the renderer uploaded the slot's tile. */
    public void clearDirty(int slot) {
        dirtyBySlot[slot] = false;
    }

    /** Drops every map (resource reload): all slots free, versions keep counting. */
    public void clear() {
        Arrays.fill(tableSlots, -1);
        liveCount = 0;
        freeCount = 0;
        for (int s = capacity - 1; s >= 0; s--) {
            slotByFreeList[freeCount++] = s;
            dirtyBySlot[s] = false;
        }
    }
}
