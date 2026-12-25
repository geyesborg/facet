package org.soutalab.facet.forge.lod;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Pure-Java flat region persistent cache for Lane 4 ({@code .flod}, DESIGN-LANE4 §2.4):
 * avoids SQLite WAL bloat, lock contention, and JNI dependencies.
 * <p>
 * File layout ({@code r.<rx>.<rz>.flod}, 32&times;32 = 1,024 chunks per region):
 * <ul>
 *   <li>Fixed 8 KiB header (8,192 bytes): 1,024 entries &times; 8 bytes =
 *       {@code int32 offset | uint16 compressedLen | uint16 timestampMin}.</li>
 *   <li>Appended LZ4-compressed {@link ColumnarSpan.ColumnGrid} payloads (8-byte magic + uncompressed
 *       size + LZ4 block bytes).</li>
 * </ul>
 * <p>
 * Payload format v2 (magic {@code FLOE}, DIAG-LANE4 seat #5): the uncompressed payload starts
 * with a {@link LodPalette} snapshot — entry count, then per entry
 * {@code materialId(i32) rgb24(i32) alpha6(i32) spanFlags(i32) materialClass(i32) usesBiomeTint(u8)} —
 * followed by the v1 grid body. Material ids are run-local registration order, so a reader with
 * a target palette remaps every span id through the snapshot's attribute tuples; raw ids are
 * never trusted across runs. Payloads with the v1 magic ({@code FLOD}) are ignored (read as
 * absent) so stale caches regenerate safely.
 */
public final class LodDiskStore {

    public static final int REGION_CHUNKS = 32;
    public static final int HEADER_ENTRIES = REGION_CHUNKS * REGION_CHUNKS; // 1024
    public static final int HEADER_BYTES = HEADER_ENTRIES * 8;              // 8192 (exact 8 KiB)
    private static final int PAYLOAD_MAGIC_V1 = 0x464C4F44; // "FLOD" (pre-palette-snapshot; ignored)
    private static final int PAYLOAD_MAGIC = 0x464C4F46;    // "FLOF" (v3: grids baked with above-cell light compensation; v2 entries are ignored and re-decoded)

    private final Path baseDir;
    private final ConcurrentHashMap<Long, Object> regionLocks = new ConcurrentHashMap<>();

    public LodDiskStore(Path baseDir) {
        this.baseDir = baseDir;
    }

    public Path baseDir() {
        return baseDir;
    }

    public Path regionFile(int dimensionId, int chunkX, int chunkZ) {
        int rx = chunkX >> 5;
        int rz = chunkZ >> 5;
        return baseDir.resolve("dim" + dimensionId).resolve("r." + rx + "." + rz + ".flod");
    }

    /** Writes one 8×8 L1 chunk {@link ColumnarSpan.ColumnGrid} into its {@code .flod} region file. */
    public void writeChunk(int dimensionId, int chunkX, int chunkZ, ColumnarSpan.ColumnGrid grid) throws IOException {
        writeChunk(dimensionId, chunkX, chunkZ, grid, null);
    }

    /**
     * Writes one chunk together with a snapshot of {@code palette} (v2 payload). When
     * {@code palette} is null the payload carries an empty snapshot and can only be read back
     * without a target palette (raw ids preserved).
     */
    public void writeChunk(int dimensionId, int chunkX, int chunkZ, ColumnarSpan.ColumnGrid grid,
                           LodPalette palette) throws IOException {
        if (grid == null || grid.width != LodColumnIngester.L1_CHUNK_COLS) {
            return;
        }
        int rx = chunkX >> 5;
        int rz = chunkZ >> 5;
        int lx = chunkX & 31;
        int lz = chunkZ & 31;
        int slot = lz * REGION_CHUNKS + lx;

        byte[] raw = encodeGrid(grid, palette);
        byte[] compressed = lz4Compress(raw);
        if (compressed.length > 65535) {
            return; // Exceeds 16-bit compressedLen slot; skip
        }

        byte[] frame = new byte[8 + compressed.length];
        ByteBuffer fb = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        fb.putInt(PAYLOAD_MAGIC);
        fb.putInt(raw.length);
        fb.put(compressed);

        Path file = regionFile(dimensionId, chunkX, chunkZ);
        Object lock = regionLocks.computeIfAbsent(regionKey(dimensionId, rx, rz), k -> new Object());
        synchronized (lock) {
            Files.createDirectories(file.getParent());
            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
                if (raf.length() < HEADER_BYTES) {
                    raf.setLength(HEADER_BYTES);
                }
                long writeOffset = raf.length();
                if (writeOffset > Integer.MAX_VALUE) {
                    return;
                }
                raf.seek(writeOffset);
                raf.write(frame);

                int tsMin = (int) ((System.currentTimeMillis() / 60_000L) & 0xFFFFL);
                ByteBuffer hb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
                hb.putInt((int) writeOffset);
                hb.putShort((short) compressed.length);
                hb.putShort((short) tsMin);
                raf.seek((long) slot * 8L);
                raf.write(hb.array());
            }
        }
    }

    /** Reads one 8×8 L1 chunk {@link ColumnarSpan.ColumnGrid} from {@code .flod}, or {@code null} if absent. */
    public ColumnarSpan.ColumnGrid readChunk(int dimensionId, int chunkX, int chunkZ) throws IOException {
        return readChunk(dimensionId, chunkX, chunkZ, null);
    }

    /**
     * Reads one chunk, remapping span material ids into {@code targetPalette} through the
     * persisted palette snapshot when a target palette is given. Returns {@code null} for
     * absent chunks, legacy v1 payloads, and payloads whose snapshot cannot cover the grid's
     * material ids (the caller then regenerates the chunk from the world).
     */
    public ColumnarSpan.ColumnGrid readChunk(int dimensionId, int chunkX, int chunkZ,
                                             LodPalette targetPalette) throws IOException {
        int rx = chunkX >> 5;
        int rz = chunkZ >> 5;
        int lx = chunkX & 31;
        int lz = chunkZ & 31;
        int slot = lz * REGION_CHUNKS + lx;

        Path file = regionFile(dimensionId, chunkX, chunkZ);
        if (!Files.exists(file)) {
            return null;
        }
        Object lock = regionLocks.computeIfAbsent(regionKey(dimensionId, rx, rz), k -> new Object());
        synchronized (lock) {
            if (!Files.exists(file)) {
                return null;
            }
            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
                if (raf.length() < HEADER_BYTES) {
                    return null;
                }
                byte[] hBytes = new byte[8];
                raf.seek((long) slot * 8L);
                raf.readFully(hBytes);
                ByteBuffer hb = ByteBuffer.wrap(hBytes).order(ByteOrder.LITTLE_ENDIAN);
                int offset = hb.getInt();
                int compLen = hb.getShort() & 0xFFFF;
                if (offset < HEADER_BYTES || compLen == 0 || (long) offset + 8L + compLen > raf.length()) {
                    return null;
                }
                byte[] frame = new byte[8 + compLen];
                raf.seek(offset);
                raf.readFully(frame);
                ByteBuffer fb = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
                int magic = fb.getInt();
                int rawLen = fb.getInt();
                if (magic != PAYLOAD_MAGIC || rawLen <= 0 || rawLen > 2 * 1024 * 1024) {
                    return null;
                }
                byte[] raw;
                try {
                    raw = lz4Decompress(frame, 8, compLen, rawLen);
                } catch (IllegalArgumentException corrupt) {
                    return null;
                }
                return decodeGrid(raw, targetPalette);
            }
        }
    }

    /**
     * Lightweight existence check over the chunk range
     * {@code [minChunkX..maxChunkX] × [minChunkZ..maxChunkZ]} (inclusive): reads only the
     * fixed 8 KiB headers of the covering region files, never a payload (DIAG-LANE4 seat #3b).
     * Returns true when at least one slot in range holds a payload entry.
     */
    public boolean hasAnyChunkInRegionRange(int dimensionId, int minChunkX, int minChunkZ,
                                            int maxChunkX, int maxChunkZ) {
        if (minChunkX > maxChunkX || minChunkZ > maxChunkZ) {
            return false;
        }
        int minRx = minChunkX >> 5;
        int maxRx = maxChunkX >> 5;
        int minRz = minChunkZ >> 5;
        int maxRz = maxChunkZ >> 5;
        byte[] header = new byte[HEADER_BYTES];
        for (int rz = minRz; rz <= maxRz; rz++) {
            for (int rx = minRx; rx <= maxRx; rx++) {
                Path file = baseDir.resolve("dim" + dimensionId).resolve("r." + rx + "." + rz + ".flod");
                if (!Files.exists(file)) {
                    continue;
                }
                Object lock = regionLocks.computeIfAbsent(regionKey(dimensionId, rx, rz), k -> new Object());
                synchronized (lock) {
                    try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
                        if (raf.length() < HEADER_BYTES) {
                            continue;
                        }
                        raf.readFully(header);
                    } catch (IOException e) {
                        continue;
                    }
                }
                ByteBuffer hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int lx0 = Math.max(0, minChunkX - (rx << 5));
                int lx1 = Math.min(REGION_CHUNKS - 1, maxChunkX - (rx << 5));
                int lz0 = Math.max(0, minChunkZ - (rz << 5));
                int lz1 = Math.min(REGION_CHUNKS - 1, maxChunkZ - (rz << 5));
                for (int lz = lz0; lz <= lz1; lz++) {
                    for (int lx = lx0; lx <= lx1; lx++) {
                        int slot = lz * REGION_CHUNKS + lx;
                        int offset = hb.getInt(slot * 8);
                        int compLen = hb.getShort(slot * 8 + 4) & 0xFFFF;
                        if (offset >= HEADER_BYTES && compLen > 0) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** Deletes all cached {@code .flod} files under {@link #baseDir}. */
    public long clearAll() throws IOException {
        if (!Files.exists(baseDir)) {
            return 0L;
        }
        final long[] deleted = {0L};
        try (var stream = Files.walk(baseDir)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                if (!p.equals(baseDir)) {
                    try {
                        if (Files.isRegularFile(p)) {
                            deleted[0] += Files.size(p);
                        }
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                }
            });
        }
        return deleted[0];
    }

    /**
     * Checks whether a singleplayer Anvil {@code .mca} region file already contains a generated
     * chunk at {@code (chunkX, chunkZ)} without forcing server-side generation (§1.2, §2.4).
     */
    public static boolean hasExistingMcaChunk(Path regionDir, int chunkX, int chunkZ) {
        if (regionDir == null) return false;
        int rx = chunkX >> 5;
        int rz = chunkZ >> 5;
        Path mca = regionDir.resolve("r." + rx + "." + rz + ".mca");
        if (!Files.exists(mca)) return false;
        int slot = (chunkZ & 31) * 32 + (chunkX & 31);
        try (RandomAccessFile raf = new RandomAccessFile(mca.toFile(), "r")) {
            if (raf.length() < 4096) return false;
            raf.seek((long) slot * 4L);
            int loc = raf.readInt();
            return loc != 0;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Opens a raw decompressed NBT stream for an existing chunk inside a singleplayer {@code .mca}
     * region file (Virtual Thread I/O friendly), returning {@code null} if not generated.
     */
    public static DataInputStream openMcaChunkNbtStream(Path regionDir, int chunkX, int chunkZ) throws IOException {
        if (regionDir == null) return null;
        int rx = chunkX >> 5;
        int rz = chunkZ >> 5;
        Path mca = regionDir.resolve("r." + rx + "." + rz + ".mca");
        if (!Files.exists(mca)) return null;
        int slot = (chunkZ & 31) * 32 + (chunkX & 31);
        try (RandomAccessFile raf = new RandomAccessFile(mca.toFile(), "r")) {
            if (raf.length() < 4096) return null;
            raf.seek((long) slot * 4L);
            int loc = raf.readInt();
            int sectorOffset = (loc >>> 8) & 0xFFFFFF;
            int sectorCount = loc & 0xFF;
            if (sectorOffset < 2 || sectorCount == 0) return null;
            long byteOffset = (long) sectorOffset * 4096L;
            if (byteOffset + 5 > raf.length()) return null;
            raf.seek(byteOffset);
            int length = raf.readInt();
            int compressionType = raf.readUnsignedByte();
            if (length <= 1 || byteOffset + 4 + length > raf.length()) return null;
            byte[] compressed = new byte[length - 1];
            raf.readFully(compressed);
            ByteArrayInputStream bais = new ByteArrayInputStream(compressed);
            if (compressionType == 1) {
                return new DataInputStream(new GZIPInputStream(bais));
            } else if (compressionType == 2) {
                return new DataInputStream(new InflaterInputStream(bais));
            }
            return null;
        }
    }

    // --- Grid binary serialization ---

    private static final int PALETTE_ENTRY_BYTES = 21; // 5 x i32 + 1 x u8

    static byte[] encodeGrid(ColumnarSpan.ColumnGrid grid) {
        return encodeGrid(grid, null);
    }

    static byte[] encodeGrid(ColumnarSpan.ColumnGrid grid, LodPalette palette) {
        java.util.List<LodPalette.Entry> snapshot = palette != null
                ? palette.snapshotEntries() : java.util.List.of();
        int cols = grid.width * grid.width;
        int bytes = 4 + snapshot.size() * PALETTE_ENTRY_BYTES + 8 + cols + grid.spans.length * 8;
        ByteBuffer buf = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(snapshot.size());
        for (LodPalette.Entry e : snapshot) {
            buf.putInt(e.materialId());
            buf.putInt(e.rgb24());
            buf.putInt(e.alpha6());
            buf.putInt(e.spanFlags());
            buf.putInt(e.materialClass());
            buf.put((byte) (e.usesBiomeTint() ? 1 : 0));
        }
        buf.putInt(grid.width);
        buf.putInt(grid.spans.length);
        for (int i = 0; i < cols; i++) {
            buf.put((byte) Math.min(255, grid.lengths[i]));
        }
        for (long span : grid.spans) {
            buf.putLong(span);
        }
        return buf.array();
    }

    static ColumnarSpan.ColumnGrid decodeGrid(byte[] data) {
        return decodeGrid(data, null);
    }

    static ColumnarSpan.ColumnGrid decodeGrid(byte[] data, LodPalette targetPalette) {
        if (data == null || data.length < 4) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int snapshotCount = buf.getInt();
        if (snapshotCount < 0 || snapshotCount > LodPalette.MAX_MATERIALS
                || (long) snapshotCount * PALETTE_ENTRY_BYTES + 8L > buf.remaining()) {
            return null;
        }
        // Remap table indexed by persisted materialId; -1 = snapshot does not cover the id.
        int[] remap = null;
        if (targetPalette != null) {
            remap = new int[Math.max(1, snapshotCount + 1)];
            Arrays.fill(remap, -1);
            remap[0] = LodPalette.AIR_ID;
        }
        for (int i = 0; i < snapshotCount; i++) {
            int id = buf.getInt();
            int rgb24 = buf.getInt();
            int alpha6 = buf.getInt();
            int spanFlags = buf.getInt();
            int materialClass = buf.getInt();
            boolean usesBiomeTint = buf.get() != 0;
            if (id < 0 || id > LodPalette.MAX_MATERIALS) {
                return null;
            }
            if (spanFlags < 0 || spanFlags > 0x1FF || materialClass < 0 || materialClass > 0xFF) {
                // Snapshot entry does not fit the packed span/quad fields: refuse the
                // whole chunk so the caller regenerates it instead of aliasing a material.
                return null;
            }
            if (remap != null && id > 0) {
                if (id >= remap.length) {
                    int oldLength = remap.length;
                    remap = Arrays.copyOf(remap, id + 1);
                    Arrays.fill(remap, oldLength, remap.length, -1);
                }
                int remapped = targetPalette.findOrRegisterSynthetic(
                        rgb24, alpha6, spanFlags, materialClass, usesBiomeTint);
                if (remapped == LodPalette.AIR_ID) {
                    // Target palette is full and this material is not already in it:
                    // refuse the chunk instead of rewriting its spans to stored air.
                    return null;
                }
                remap[id] = remapped;
            }
        }
        int width = buf.getInt();
        int spanCount = buf.getInt();
        if (width <= 0 || width > 64 || spanCount < 0) {
            return null;
        }
        int cols = width * width;
        if ((long) cols + (long) spanCount * 8L > buf.remaining()) {
            return null;
        }
        int[] offsets = new int[cols];
        int[] lengths = new int[cols];
        int cursor = 0;
        for (int i = 0; i < cols; i++) {
            int len = buf.get() & 0xFF;
            offsets[i] = cursor;
            lengths[i] = len;
            cursor += len;
        }
        if (cursor > spanCount) {
            return null;
        }
        long[] spans = new long[spanCount];
        for (int i = 0; i < spanCount; i++) {
            spans[i] = buf.getLong();
        }
        if (remap != null) {
            for (int i = 0; i < spanCount; i++) {
                int matId = ColumnarSpan.materialId(spans[i]);
                if (matId == 0) {
                    continue;
                }
                if (matId >= remap.length || remap[matId] < 0) {
                    // The snapshot cannot vouch for this id: refuse the whole chunk so the
                    // caller regenerates it instead of rendering a wrong material.
                    return null;
                }
                if (remap[matId] != matId) {
                    spans[i] = (spans[i] & ~(0xFFFFL << 16)) | (((long) remap[matId]) << 16);
                }
            }
        }
        return new ColumnarSpan.ColumnGrid(width, spans, offsets, lengths);
    }

    // --- Pure-Java LZ4 block codec (standard LZ4 block format, zero native/external deps) ---

    private static final int LZ4_HASH_LOG = 12;
    private static final int LZ4_HASH_SIZE = 1 << LZ4_HASH_LOG;
    private static final int LZ4_MIN_MATCH = 4;

    public static byte[] lz4Compress(byte[] src) {
        int srcLen = src.length;
        int maxDst = srcLen + (srcLen / 255) + 16;
        byte[] dst = new byte[maxDst];
        int[] hashTable = new int[LZ4_HASH_SIZE];
        Arrays.fill(hashTable, -1);

        int s = 0;
        int anchor = 0;
        int d = 0;
        int limit = srcLen - 5;

        while (s < limit) {
            int seq = readIntLE(src, s);
            int h = ((seq * 0x9E3779B1) >>> (32 - LZ4_HASH_LOG)) & (LZ4_HASH_SIZE - 1);
            int ref = hashTable[h];
            hashTable[h] = s;

            if (ref >= 0 && (s - ref) < 65535 && readIntLE(src, ref) == seq) {
                int matchLen = LZ4_MIN_MATCH;
                int maxMatch = srcLen - s;
                while (matchLen < maxMatch && src[ref + matchLen] == src[s + matchLen]) {
                    matchLen++;
                }

                int litLen = s - anchor;
                int mlCode = matchLen - LZ4_MIN_MATCH;
                dst[d++] = (byte) ((Math.min(litLen, 15) << 4) | Math.min(mlCode, 15));
                if (litLen >= 15) {
                    int rem = litLen - 15;
                    while (rem >= 255) {
                        dst[d++] = (byte) 255;
                        rem -= 255;
                    }
                    dst[d++] = (byte) rem;
                }
                System.arraycopy(src, anchor, dst, d, litLen);
                d += litLen;

                int offset = s - ref;
                dst[d++] = (byte) (offset & 0xFF);
                dst[d++] = (byte) ((offset >>> 8) & 0xFF);

                if (mlCode >= 15) {
                    int rem = mlCode - 15;
                    while (rem >= 255) {
                        dst[d++] = (byte) 255;
                        rem -= 255;
                    }
                    dst[d++] = (byte) rem;
                }

                s += matchLen;
                anchor = s;
            } else {
                s++;
            }
        }

        // Trailing literals
        int lastLit = srcLen - anchor;
        dst[d++] = (byte) (Math.min(lastLit, 15) << 4);
        if (lastLit >= 15) {
            int rem = lastLit - 15;
            while (rem >= 255) {
                dst[d++] = (byte) 255;
                rem -= 255;
            }
            dst[d++] = (byte) rem;
        }
        System.arraycopy(src, anchor, dst, d, lastLit);
        d += lastLit;
        return Arrays.copyOf(dst, d);
    }

    public static byte[] lz4Decompress(byte[] src, int srcOff, int srcLen, int rawLen) {
        if (src == null || srcOff < 0 || srcLen < 0 || rawLen < 0 || srcOff + srcLen > src.length) {
            throw new IllegalArgumentException("invalid LZ4 buffer bounds");
        }
        byte[] dst = new byte[rawLen];
        int s = srcOff;
        int sEnd = srcOff + srcLen;
        int d = 0;

        while (s < sEnd) {
            int token = src[s++] & 0xFF;
            int litLen = token >>> 4;
            if (litLen == 15) {
                int b;
                do {
                    if (s >= sEnd) {
                        throw new IllegalArgumentException("truncated LZ4 literal length");
                    }
                    b = src[s++] & 0xFF;
                    litLen += b;
                } while (b == 255);
            }
            if (litLen < 0 || s + litLen > sEnd || d + litLen > rawLen) {
                throw new IllegalArgumentException("corrupt LZ4 literal run");
            }
            System.arraycopy(src, s, dst, d, litLen);
            s += litLen;
            d += litLen;
            if (s >= sEnd) {
                break;
            }

            if (s + 2 > sEnd) {
                throw new IllegalArgumentException("truncated LZ4 match offset");
            }
            int offset = (src[s++] & 0xFF) | ((src[s++] & 0xFF) << 8);
            if (offset <= 0 || offset > d) {
                throw new IllegalArgumentException("corrupt LZ4 match offset: " + offset);
            }
            int matchLen = (token & 0xF) + LZ4_MIN_MATCH;
            if ((token & 0xF) == 15) {
                int b;
                do {
                    if (s >= sEnd) {
                        throw new IllegalArgumentException("truncated LZ4 match length");
                    }
                    b = src[s++] & 0xFF;
                    matchLen += b;
                } while (b == 255);
            }
            if (matchLen < 0 || d + matchLen > rawLen) {
                throw new IllegalArgumentException("corrupt LZ4 match length");
            }
            int ref = d - offset;
            for (int i = 0; i < matchLen; i++) {
                dst[d++] = dst[ref + i];
            }
        }
        return dst;
    }

    private static int readIntLE(byte[] a, int i) {
        return (a[i] & 0xFF)
                | ((a[i + 1] & 0xFF) << 8)
                | ((a[i + 2] & 0xFF) << 16)
                | ((a[i + 3] & 0xFF) << 24);
    }

    private static long regionKey(int dim, int rx, int rz) {
        return (((long) (dim & 0xFF)) << 52) | (((long) (rx & 0x3FFFFFF)) << 26) | (rz & 0x3FFFFFFL);
    }
}
