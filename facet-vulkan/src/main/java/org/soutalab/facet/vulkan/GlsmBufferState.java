package org.soutalab.facet.vulkan;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * GLSM stage 3, GAP-ST-2 (census S-3, plus S-5 pixel store and the S-24 readable-range
 * record as its in-count sub-parts, and the Q-7 map answers that read this storage):
 * the owner of buffer bindings and buffer storage.
 * <p>
 * Bindings keep the stub's flat shape (target constants are dense, well under 0x10000;
 * index 0 = unbound name 0). Storage is the same name -&gt; ByteBuffer store the stub's
 * BufferStorageRecord operates on; the record class keeps working on the map this owner
 * hands out, so the move changes ownership, not the storage mechanics. Pixel-store state
 * (S-5) and the readable-range record (S-24, the decode basis ReadableMemoryRanges reads)
 * move with it because every consumer of both is a buffer/pixel transfer.
 */
public final class GlsmBufferState {
    private static final int FLAT_MAP_SIZE = 0x10000;
    private static final GlsmBufferState CURRENT = new GlsmBufferState();

    public static GlsmBufferState current() { return CURRENT; }

    private final int[] bindings = new int[FLAT_MAP_SIZE];
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<ByteBuffer> store =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<ByteBuffer>();
    /**
     * Per-name content generations, bumped by every write the mirror routes make to a
     * name's storage (respec, sub-data write, map flush). The resource store's mirror
     * adoption is a point-in-time copy; the generation is the freshness signal that
     * tells it the copy went stale, the same role the native buffers' invalidation
     * hook plays for their adoptions.
     */
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap generations =
            new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    /** Readable ranges per buffer name: {address, length} pairs, S-24. */
    private final Map<Integer, long[]> readableRanges = new HashMap<Integer, long[]>();

    // Pixel store (S-5), at GL's initial values as the stub records them.
    private int unpackAlignment = 4;
    private int unpackRowLength;
    private int unpackSkipPixels, unpackSkipRows;
    private int packAlignment = 4;
    private int packRowLength;
    private int packSkipPixels, packSkipRows;

    private long version;

    private GlsmBufferState() {
    }

    public void bind(int target, int name) {
        if (target < 0 || target >= FLAT_MAP_SIZE) return;
        if (this.bindings[target] != name) {
            this.bindings[target] = name;
            this.version++;
        }
    }

    public int bound(int target) {
        return target >= 0 && target < FLAT_MAP_SIZE ? this.bindings[target] : 0;
    }

    /** The live storage map BufferStorageRecord operates on (the stub's fastutil shape). */
    public it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<ByteBuffer> store() { return this.store; }

    public void putStorage(int name, ByteBuffer buffer) {
        this.store.put(name, buffer);
        this.version++;
        noteStorageWrite(name);
    }

    public ByteBuffer storage(int name) { return this.store.get(name); }

    /** The content generation of {@code name}'s storage: 0 until the first recorded write. */
    public int generation(int name) { return this.generations.get(name); }

    /** Records a write to {@code name}'s storage, so adopted copies of it read as stale. */
    public void noteStorageWrite(int name) {
        this.generations.put(name, this.generations.get(name) + 1);
        this.version++;
    }

    public ByteBuffer removeStorage(int name) {
        ByteBuffer removed = this.store.remove(name);
        this.readableRanges.remove(name);
        this.generations.remove(name);
        if (removed != null) this.version++;
        return removed;
    }

    public void readableRange(int name, long address, long length) {
        this.readableRanges.put(name, new long[] {address, length});
    }

    /** @return {address, length} for the name, or null when no range was recorded. */
    public long[] readableRange(int name) { return this.readableRanges.get(name); }

    /**
     * Records a pixel-store value with the stub record's exact semantics: unpack alignment is
     * sanitised to a legal GL value (1, 2 or 8, else 4), lengths and skips clamp at zero, and
     * GL_UNPACK_ROW_LENGTH is 0x0CF2 (the landed owner keyed it at 0x0CF7, which is
     * GL_UNPACK_IMAGE_HEIGHT - corrected here at the rewiring, before any route read it).
     * PACK_* pnames keep their own fields, as landed.
     */
    public void pixelStore(int pname, int value) {
        switch (pname) {
            case 0x0CF5: this.unpackAlignment = value == 1 || value == 2 || value == 8 ? value : 4; break;
            case 0x0CF2: this.unpackRowLength = Math.max(0, value); break;
            case 0x0CF4: this.unpackSkipPixels = Math.max(0, value); break;
            case 0x0CF3: this.unpackSkipRows = Math.max(0, value); break;
            case 0x0D05: this.packAlignment = value; break;     // GL_PACK_ALIGNMENT
            case 0x0D02: this.packRowLength = value; break;     // GL_PACK_ROW_LENGTH
            case 0x0D04: this.packSkipPixels = value; break;    // GL_PACK_SKIP_PIXELS
            case 0x0D03: this.packSkipRows = value; break;      // GL_PACK_SKIP_ROWS
            default: break;
        }
        this.version++;
    }

    public int unpackAlignment() { return this.unpackAlignment; }
    public int unpackRowLength() { return this.unpackRowLength; }
    public int unpackSkipPixels() { return this.unpackSkipPixels; }
    public int unpackSkipRows() { return this.unpackSkipRows; }

    /** Clears every target binding that names {@code name} (the stub forgetBuffer sweep). */
    public void unbindName(int name) {
        for (int target = 0; target < FLAT_MAP_SIZE; target++) {
            if (this.bindings[target] == name) {
                this.bindings[target] = 0;
                this.version++;
            }
        }
    }

    public int pixelStore(int pname) {
        switch (pname) {
            case 0x0CF5: return this.unpackAlignment;
            case 0x0CF2: return this.unpackRowLength;
            case 0x0CF4: return this.unpackSkipPixels;
            case 0x0CF3: return this.unpackSkipRows;
            case 0x0D05: return this.packAlignment;
            case 0x0D02: return this.packRowLength;
            case 0x0D04: return this.packSkipPixels;
            case 0x0D03: return this.packSkipRows;
            default: return 0;
        }
    }

    public long version() { return this.version; }
}
