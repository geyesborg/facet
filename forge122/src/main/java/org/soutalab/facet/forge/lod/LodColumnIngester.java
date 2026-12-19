package org.soutalab.facet.forge.lod;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.Arrays;

/**
 * Lightweight column ingester (DESIGN-LANE4 §2.4): extracts L1-resolution (2×2 horizontal
 * subsampled, 8×8 columns per 16×16 chunk) {@link ColumnarSpan.ColumnGrid}s directly from
 * Minecraft {@link Chunk} / {@link ExtendedBlockStorage} arrays with minimal
 * allocation (&lt;40 µs/chunk target), plus a pure-Java entrypoint for offline / unit-test inputs.
 *
 * <p>Stateless: all scratch is call-local, so one shared instance is safe to call concurrently
 * from the frame thread (live chunk ingest) and the integrated-server thread (supplied-chunk
 * ingest). Do not add mutable instance state.
 */
public final class LodColumnIngester {

    public static final int L1_CHUNK_COLS = 8;

    /**
     * Extracts an 8×8 (L1, 2×2 subsampled) {@link ColumnarSpan.ColumnGrid} from a loaded Minecraft
     * {@link Chunk}. Samples at even coordinates {@code (x*2, z*2)} while propagating maximum
     * block/sky light from the 2×2 footprint so torches/lava never disappear.
     */
    public ColumnarSpan.ColumnGrid ingestChunkL1(World world, Chunk chunk, LodPalette palette) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        int topSection = -1;
        for (int s = sections.length - 1; s >= 0; s--) {
            if (sections[s] != null && !sections[s].isEmpty()) {
                topSection = s;
                break;
            }
        }
        if (topSection < 0) {
            return ColumnarSpan.ColumnGrid.empty(L1_CHUNK_COLS);
        }

        int chunkBaseX = chunk.x << 4;
        int chunkBaseZ = chunk.z << 4;
        int maxYExcl = (topSection + 1) << 4;

        int[] offsets = new int[L1_CHUNK_COLS * L1_CHUNK_COLS];
        int[] lengths = new int[L1_CHUNK_COLS * L1_CHUNK_COLS];
        long[] out = new long[512];
        int outCursor = 0;
        // Call-local scratch: this instance is shared between the frame thread and the
        // integrated-server thread, so per-call state must not live in fields.
        long[] colScratch = new long[256];
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

        for (int lz = 0; lz < L1_CHUNK_COLS; lz++) {
            int bx = 0;
            int bz = lz << 1;
            for (int lx = 0; lx < L1_CHUNK_COLS; lx++) {
                bx = lx << 1;
                mutablePos.setPos(chunkBaseX + bx, 64, chunkBaseZ + bz);
                int grassTint15 = ColumnarSpan.TINT_WHITE_RGB15;
                int foliageTint15 = ColumnarSpan.TINT_WHITE_RGB15;
                int waterTint15 = ColumnarSpan.TINT_WHITE_RGB15;
                try {
                    Biome biome = chunk.getBiome(mutablePos, world.getBiomeProvider());
                    if (biome != null) {
                        int gc = biome.getGrassColorAtPos(mutablePos);
                        int fc = biome.getFoliageColorAtPos(mutablePos);
                        int wc = biome.getWaterColorMultiplier();
                        grassTint15 = ColumnarSpan.packRgb15((gc >>> 16) & 0xFF, (gc >>> 8) & 0xFF, gc & 0xFF);
                        foliageTint15 = ColumnarSpan.packRgb15((fc >>> 16) & 0xFF, (fc >>> 8) & 0xFF, fc & 0xFF);
                        waterTint15 = ColumnarSpan.packRgb15((wc >>> 16) & 0xFF, (wc >>> 8) & 0xFF, wc & 0xFF);
                    }
                } catch (Throwable ignored) {
                    // Keep white fallback tint
                }

                int spanCount = 0;
                int runStart = -1;
                int runMat = 0;
                int runTint = ColumnarSpan.TINT_WHITE_RGB15;
                int runSky = 0;
                int runBlock = 0;
                int runFlags = 0;

                for (int secIdx = 0; secIdx <= topSection; secIdx++) {
                    ExtendedBlockStorage ebs = sections[secIdx];
                    if (ebs == null || ebs.isEmpty()) {
                        if (runStart >= 0) {
                            colScratch[spanCount++] = ColumnarSpan.pack(
                                    runStart, (secIdx << 4) - 1, runMat, runTint, runSky, runBlock, runFlags);
                            runStart = -1;
                        }
                        continue;
                    }
                    int baseY = secIdx << 4;
                    for (int sy = 0; sy < 16; sy++) {
                        int y = baseY + sy;
                        IBlockState state = ebs.get(bx, sy, bz);
                        mutablePos.setPos(chunkBaseX + bx, y, chunkBaseZ + bz);
                        int matId = palette.idForState(state, world, mutablePos);

                        if (matId == LodPalette.AIR_ID) {
                            // Propagate emissive light from excluded decorations (e.g. torches) to span below
                            if (runStart >= 0) {
                                int bl = Math.max(
                                        Math.max(ebs.getBlockLight(bx, sy, bz), ebs.getBlockLight(bx + 1, sy, bz)),
                                        Math.max(ebs.getBlockLight(bx, sy, bz + 1), ebs.getBlockLight(bx + 1, sy, bz + 1)));
                                if (bl > runBlock) {
                                    runBlock = bl;
                                }
                                colScratch[spanCount++] = ColumnarSpan.pack(
                                        runStart, y - 1, runMat, runTint, runSky, runBlock, runFlags);
                                runStart = -1;
                            }
                            continue;
                        }

                        LodPalette.Entry entry = palette.entry(matId);
                        int tint = ColumnarSpan.TINT_WHITE_RGB15;
                        if (entry.usesBiomeTint()) {
                            if ((entry.spanFlags() & ColumnarSpan.FLAG_WATER) != 0) {
                                tint = waterTint15;
                            } else if ((entry.spanFlags() & ColumnarSpan.FLAG_LEAF) != 0) {
                                tint = foliageTint15;
                            } else {
                                tint = grassTint15;
                            }
                        }

                        boolean hasSky = world.provider.hasSkyLight();
                        boolean ebsHasSky = hasSky && ebs.getSkyLight() != null;
                        int sk = ebsHasSky ? ebs.getSkyLight(bx, sy, bz) : 0;
                        int bl = ebs.getBlockLight(bx, sy, bz);
                        if (sy + 1 < 16) {
                            if (ebsHasSky) {
                                sk = Math.max(sk, ebs.getSkyLight(bx, sy + 1, bz));
                            }
                            bl = Math.max(bl, ebs.getBlockLight(bx, sy + 1, bz));
                        } else if (secIdx + 1 < sections.length) {
                            ExtendedBlockStorage above = sections[secIdx + 1];
                            if (above != null) {
                                if (hasSky && above.getSkyLight() != null) {
                                    sk = Math.max(sk, above.getSkyLight(bx, 0, bz));
                                }
                                bl = Math.max(bl, above.getBlockLight(bx, 0, bz));
                            } else if (hasSky) {
                                sk = 15;
                            }
                        } else if (hasSky) {
                            sk = 15;
                        }
                        int fl = entry.spanFlags();

                        if (runStart >= 0 && runMat == matId && runTint == tint && runFlags == fl
                                && Math.abs(runSky - sk) <= 1 && Math.abs(runBlock - bl) <= 1) {
                            if (sk > runSky) runSky = sk;
                            if (bl > runBlock) runBlock = bl;
                        } else {
                            if (runStart >= 0) {
                                colScratch[spanCount++] = ColumnarSpan.pack(
                                        runStart, y - 1, runMat, runTint, runSky, runBlock, runFlags);
                            }
                            runStart = y;
                            runMat = matId;
                            runTint = tint;
                            runSky = sk;
                            runBlock = bl;
                            runFlags = fl;
                        }
                    }
                }
                if (runStart >= 0) {
                    colScratch[spanCount++] = ColumnarSpan.pack(
                            runStart, maxYExcl - 1, runMat, runTint, runSky, runBlock, runFlags);
                }

                if (outCursor + spanCount > out.length) {
                    out = Arrays.copyOf(out, Math.max(out.length * 2, outCursor + spanCount));
                }
                System.arraycopy(colScratch, 0, out, outCursor, spanCount);
                int colIdx = lz * L1_CHUNK_COLS + lx;
                offsets[colIdx] = outCursor;
                lengths[colIdx] = spanCount;
                outCursor += spanCount;
            }
        }

        return new ColumnarSpan.ColumnGrid(L1_CHUNK_COLS, Arrays.copyOf(out, outCursor), offsets, lengths);
    }

    /**
     * Pure-Java ingestion helper for a {@code width × height × width} material grid (used by unit
     * tests and offline `.mca` decoders without needing a live Minecraft {@link World}).
     * Indexing: {@code (y * width + z) * width + x}.
     */
    public static ColumnarSpan.ColumnGrid ingestDenseGrid(
            int width, int height,
            int[] materialIds,
            int[] skyLights,
            int[] blockLights,
            int[] tintsRgb15,
            LodPalette palette) {
        int totalCols = width * width;
        int[] offsets = new int[totalCols];
        int[] lengths = new int[totalCols];
        long[] out = new long[Math.max(64, totalCols * 4)];
        int outCursor = 0;
        int maxY = Math.min(256, Math.max(0, height));
        long[] scratch = new long[maxY];

        for (int z = 0; z < width; z++) {
            for (int x = 0; x < width; x++) {
                int spanCount = 0;
                int runStart = -1;
                int runMat = 0;
                int runTint = ColumnarSpan.TINT_WHITE_RGB15;
                int runSky = 0;
                int runBlock = 0;
                int runFlags = 0;

                for (int y = 0; y < maxY; y++) {
                    int idx = (y * width + z) * width + x;
                    int matId = materialIds[idx];
                    if (matId == LodPalette.AIR_ID) {
                        if (runStart >= 0) {
                            scratch[spanCount++] = ColumnarSpan.pack(
                                    runStart, y - 1, runMat, runTint, runSky, runBlock, runFlags);
                            runStart = -1;
                        }
                        continue;
                    }
                    LodPalette.Entry e = palette.entry(matId);
                    int tint = tintsRgb15 != null ? tintsRgb15[idx] : ColumnarSpan.TINT_WHITE_RGB15;
                    int sk = skyLights != null ? skyLights[idx] : 15;
                    int bl = blockLights != null ? blockLights[idx] : 0;
                    int fl = e.spanFlags();

                    if (runStart >= 0 && runMat == matId && runTint == tint && runFlags == fl
                            && runSky == sk && runBlock == bl) {
                        // extend run
                    } else {
                        if (runStart >= 0) {
                            scratch[spanCount++] = ColumnarSpan.pack(
                                    runStart, y - 1, runMat, runTint, runSky, runBlock, runFlags);
                        }
                        runStart = y;
                        runMat = matId;
                        runTint = tint;
                        runSky = sk;
                        runBlock = bl;
                        runFlags = fl;
                    }
                }
                if (runStart >= 0) {
                    scratch[spanCount++] = ColumnarSpan.pack(
                            runStart, maxY - 1, runMat, runTint, runSky, runBlock, runFlags);
                }

                if (outCursor + spanCount > out.length) {
                    out = Arrays.copyOf(out, Math.max(out.length * 2, outCursor + spanCount));
                }
                System.arraycopy(scratch, 0, out, outCursor, spanCount);
                int colIdx = z * width + x;
                offsets[colIdx] = outCursor;
                lengths[colIdx] = spanCount;
                outCursor += spanCount;
            }
        }
        return new ColumnarSpan.ColumnGrid(width, Arrays.copyOf(out, outCursor), offsets, lengths);
    }

    /**
     * Assembles a 32×32 voxel tile grid from a 4×4 array of 8×8 chunk grids (row-major {@code cz*4 + cx}).
     * Null entries represent unloaded/unbuilt chunks and remain empty.
     */
    public static ColumnarSpan.ColumnGrid stitch4x4Chunks(ColumnarSpan.ColumnGrid[] chunks4x4) {
        int tileW = 32;
        int totalCols = tileW * tileW;
        int[] offsets = new int[totalCols];
        int[] lengths = new int[totalCols];
        int totalSpans = 0;
        for (ColumnarSpan.ColumnGrid g : chunks4x4) {
            if (g != null) {
                totalSpans += g.spans.length;
            }
        }
        long[] spans = new long[totalSpans];
        int cursor = 0;
        for (int cz = 0; cz < 4; cz++) {
            for (int lz = 0; lz < 8; lz++) {
                int tz = cz * 8 + lz;
                for (int cx = 0; cx < 4; cx++) {
                    ColumnarSpan.ColumnGrid g = chunks4x4[cz * 4 + cx];
                    for (int lx = 0; lx < 8; lx++) {
                        int tx = cx * 8 + lx;
                        int tIdx = tz * tileW + tx;
                        if (g == null) {
                            offsets[tIdx] = cursor;
                            lengths[tIdx] = 0;
                        } else {
                            int cIdx = lz * 8 + lx;
                            int len = g.lengths[cIdx];
                            offsets[tIdx] = cursor;
                            lengths[tIdx] = len;
                            if (len > 0) {
                                System.arraycopy(g.spans, g.offsets[cIdx], spans, cursor, len);
                                cursor += len;
                            }
                        }
                    }
                }
            }
        }
        return new ColumnarSpan.ColumnGrid(tileW, spans, offsets, lengths);
    }
}
