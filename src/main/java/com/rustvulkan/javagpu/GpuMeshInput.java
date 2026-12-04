/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.SectionWorld;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;

/**
 * One packed 18^3 section input volume in the exact word layout proven by
 * mesh_gpu_replay. The int array is little-endian payload words; upload code
 * copies it verbatim into the section storage buffer.
 *
 * <p>The capture is intentionally independent of wgpu and of the compile's
 * output path. JavaMesher supplies the dense resolved-model ids it already
 * resolved during the CPU compile; this class fills the remaining halo data,
 * computes vanilla's temperature-noise input per column, and evaluates the
 * conservative cell gates. If any renderable cell is ineligible the section
 * is not dispatchable and stays on the CPU mesher.</p>
 */
public final class GpuMeshInput {
    public static final int VOL = 18 * 18 * 18;
    public static final int SEC_RAW = 0;
    public static final int SEC_LIGHT = 5832;
    public static final int SEC_AO = 11664;
    public static final int SEC_RES = 17496;
    public static final int SEC_TINT = 21592;
    public static final int SEC_INFO = 25688;
    public static final int SEC_COMBINED = 29784;
    public static final int SEC_BIOME = 35616;
    public static final int SEC_TNOISE = 35940;
    public static final int SEC_STRIDE = SEC_TNOISE + 324;
    public static final int SECTION_BYTES = SEC_STRIDE * 4;

    public final int[] words = new int[SEC_STRIDE];
    public final boolean[] eligible = new boolean[4096];
    public int renderableCells;
    public int eligibleCells;
    public String firstIneligibility;
    public String haloLightIneligibility;
    public final BlockPos origin;
    public long fillLightNs;
    public long volumePackNs;
    public long arrayCopyNs;
    public long gateNs;

    private static final int ELIGIBILITY_CACHE_SIZE = 1024;
    private static final ThreadLocal<long[]> ELIGIBILITY_KEYS =
            ThreadLocal.withInitial(() -> new long[ELIGIBILITY_CACHE_SIZE]);
    private static final ThreadLocal<byte[]> ELIGIBILITY_VALUES =
            ThreadLocal.withInitial(() -> new byte[ELIGIBILITY_CACHE_SIZE]);

    private GpuMeshInput(BlockPos origin) {
        this.origin = origin;
    }

    public boolean dispatchable() {
        return haloLightIneligibility == null && renderableCells == eligibleCells;
    }

    /** Packs one section. {@code resolvedModelIds[x + 16*(z + 16*y)] is the
     * GpuMeshTable model id for MODEL cells, or 0 when the compile never
     * resolved a model there. */
    public static GpuMeshInput capture(SectionWorld world, BlockPos origin,
            GpuMeshTable table, int[] resolvedModelIds) {
        GpuMeshInput out = new GpuMeshInput(origin);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // Same completeness contract as the mesh dump: the shader may read
        // flat-light neighbor entries even when smooth AO did not query them.
        // fillAllLightData already covers the complete halo directly; filling
        // every overlapping per-cell 3x3x3 volume first was redundant and
        // dominated input packing time.
        long phaseNs = System.nanoTime();
        world.fillAllLightData();
        long fillEndNs = System.nanoTime();
        out.fillLightNs = fillEndNs - phaseNs;

        world.exportHalo(out.words, SEC_RAW, out.words, SEC_COMBINED);
        java.util.HashSet<GpuMeshTable.Facts> checkedLight = new java.util.HashSet<>();
        for (int slot = 0; slot < VOL; slot++) {
            GpuMeshTable.Facts facts = table.facts(Block.getStateById(out.words[SEC_RAW + slot]));
            if (checkedLight.add(facts) && out.haloLightIneligibility == null) {
                String reason = GpuMeshTable.lightIneligibilityReason(facts);
                if (reason != null) {
                    out.haloLightIneligibility = facts.registryName + ": " + reason;
                }
            }
        }
        // Vanilla's slab packed-light fallback reads the position below the
        // slab. The bottom halo plane itself is inside the 18^3 capture, but
        // its below position is not. Reject only the cases that can actually
        // take that fallback (zero light after emitted-light maxing); interior
        // slabs read another halo slot and remain exact.
        if (out.haloLightIneligibility == null) {
            for (int z = 0; z < 18 && out.haloLightIneligibility == null; z++) {
                for (int x = 0; x < 18; x++) {
                    int slot = x + 18 * z;
                    GpuMeshTable.Facts facts = table.facts(Block.getStateById(out.words[SEC_RAW + slot]));
                    if ((facts.classBits & GpuMeshTable.CLASS_SLAB) != 0
                            && facts.lightValue == 0 && out.words[SEC_COMBINED + slot] == 0) {
                        out.haloLightIneligibility = facts.registryName
                                + ": slab light fallback crosses the lower halo boundary";
                        break;
                    }
                }
            }
        }
        for (int z = 0; z < 18; z++) {
            for (int x = 0; x < 18; x++) {
                pos.setPos(origin.getX() + x - 1, origin.getY() - 1, origin.getZ() + z - 1);
                out.words[SEC_BIOME + x + 18 * z] = Biome.getIdForBiome(world.getBiome(pos)) & 0xff;
                int wx = origin.getX() + x - 1;
                int wz = origin.getZ() + z - 1;
                float nx = (float) wx / 8.0f;
                float nz = (float) wz / 8.0f;
                out.words[SEC_TNOISE + x + 18 * z] = Float.floatToRawIntBits(
                        (float) (TemperatureNoise.NOISE.getValue(nx, nz) * 4.0));
            }
        }

        long volumeEndNs = System.nanoTime();
        out.volumePackNs = volumeEndNs - fillEndNs;
        int[] light = world.lightDataArray();
        float[] ao = world.aoDataArray();
        if (light != null) {
            System.arraycopy(light, 0, out.words, SEC_LIGHT, VOL);
        }
        if (ao != null) {
            for (int i = 0; i < VOL; i++) {
                out.words[SEC_AO + i] = Float.floatToRawIntBits(ao[i]);
            }
        }

        for (int i = 0; i < 4096; i++) {
            out.words[SEC_RES + i] = resolvedModelIds[i];
            out.words[SEC_TINT + i] = -1;
        }
        long copyEndNs = System.nanoTime();
        out.arrayCopyNs = copyEndNs - volumeEndNs;

        int[][] biomeColumns = new int[3 * 17][];
        for (int cy = 0; cy < 16; cy++) {
            for (int cz = 0; cz < 16; cz++) {
                for (int cx = 0; cx < 16; cx++) {
                    int cell = cx + 16 * (cz + 16 * cy);
                    int vslot = (cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1));
                    int rawId = out.words[SEC_RAW + vslot];
                    IBlockState raw = Block.getStateById(rawId);
                    GpuMeshTable.Facts facts = table.facts(raw);
                    if (facts.defaultInvisible || facts.layerMask == 0) {
                        continue;
                    }
                    // Non-MODEL non-LIQUID render types produce no geometry in
                    // JavaMesher's switch and are not proof obligations.
                    if (facts.renderType != net.minecraft.util.EnumBlockRenderType.MODEL.ordinal()
                            && facts.renderType != net.minecraft.util.EnumBlockRenderType.LIQUID.ordinal()) {
                        continue;
                    }
                    out.renderableCells++;
                    int modelId = resolvedModelIds[cell];
                    long key = ((long) rawId + 1L) << 32 | (modelId + 1L);
                    int hash = (int) (key ^ (key >>> 32)) & (ELIGIBILITY_CACHE_SIZE - 1);
                    long[] keys = ELIGIBILITY_KEYS.get();
                    byte[] values = ELIGIBILITY_VALUES.get();
                    while (keys[hash] != 0 && keys[hash] != key) {
                        hash = (hash + 1) & (ELIGIBILITY_CACHE_SIZE - 1);
                    }
                    String reason = null;
                    boolean knownEligible = false;
                    if (keys[hash] == key && values[hash] == 1) {
                        knownEligible = true;
                    } else {
                        reason = table.ineligibilityReason(raw, modelId);
                        if (reason == null) {
                            keys[hash] = key;
                            values[hash] = 1;
                            knownEligible = true;
                        }
                    }
                    if (knownEligible) {
                        if (facts.tintKind >= GpuMeshTable.TINT_GRASS && facts.tintKind <= GpuMeshTable.TINT_WATER) {
                            // BlockColors' double_plant handler samples the upper half at
                            // pos.down(); above y=64 temperature varies with height.
                            int colorY = raw.getBlock() instanceof BlockDoublePlant
                                    && raw.getValue(BlockDoublePlant.HALF) == BlockDoublePlant.EnumBlockHalf.UPPER
                                    ? cy - 1 : cy;
                            out.words[SEC_TINT + cell] = blendedBiomeColor(world, origin, biomeColumns,
                                    facts.tintKind, cx, colorY, cz, pos);
                        }
                        out.eligible[cell] = true;
                        out.eligibleCells++;
                        out.words[SEC_INFO + cell] = 1;
                    } else if (out.firstIneligibility == null) {
                        out.firstIneligibility = "cell " + cell + " " + facts.registryName + ": " + reason;
                    }
                }
            }
        }
        if (out.firstIneligibility == null && out.haloLightIneligibility != null) {
            out.firstIneligibility = out.haloLightIneligibility;
        }
        out.gateNs = System.nanoTime() - copyEndNs;
        return out;
    }

    /** BiomeColorHelper.getColorAtPos exactly: the 3x3 same-height columns are
     * resolved through the same Biome methods its resolvers call (including
     * Forge's BiomeEvent hooks and biome overrides such as swamp/mesa/roofed
     * forest), then summed and integer-divided per channel. Column colours are
     * computed once per (kind, height) and shared by every cell at that height;
     * {@code cy} may be -1 for a section-bottom upper double plant. */
    private static int blendedBiomeColor(SectionWorld world, BlockPos origin, int[][] columns,
            int kind, int cx, int cy, int cz, BlockPos.MutableBlockPos pos) {
        int key = (kind - 1) * 17 + cy + 1;
        int[] colors = columns[key];
        if (colors == null) {
            colors = new int[324];
            int wy = origin.getY() + cy;
            for (int z = 0; z < 18; z++) {
                for (int x = 0; x < 18; x++) {
                    pos.setPos(origin.getX() + x - 1, wy, origin.getZ() + z - 1);
                    Biome biome = world.getBiome(pos);
                    colors[x + 18 * z] = kind == GpuMeshTable.TINT_GRASS ? biome.getGrassColorAtPos(pos)
                            : kind == GpuMeshTable.TINT_FOLIAGE ? biome.getFoliageColorAtPos(pos)
                            : biome.getWaterColor();
                }
            }
            columns[key] = colors;
        }
        int r = 0;
        int g = 0;
        int b = 0;
        for (int dz = 0; dz < 3; dz++) {
            for (int dx = 0; dx < 3; dx++) {
                int c = colors[(cx + dx) + 18 * (cz + dz)];
                r += (c & 0xff0000) >> 16;
                g += (c & 0xff00) >> 8;
                b += c & 0xff;
            }
        }
        return (r / 9 & 255) << 16 | (g / 9 & 255) << 8 | b / 9 & 255;
    }

    /** Exact read-only equivalent of the one-level NoiseGeneratorPerlin used
     * by Biome.getTemperature. Only getValue is needed; xo/yo/zo are consumed
     * from the seed sequence but are not inputs to that method. */
    private static final class TemperatureNoise {
        private static final Noise NOISE = new Noise();

        private static final class Noise {
            private static final int[][] GRAD3 = {
                {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
                {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
                {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}
            };
            private static final double SQRT3 = Math.sqrt(3.0);
            private final int[] p = new int[512];

            Noise() {
                java.util.Random seed = new java.util.Random(1234L);
                seed.nextDouble();
                seed.nextDouble();
                seed.nextDouble();
                for (int i = 0; i < 256; i++) {
                    p[i] = i;
                }
                for (int l = 0; l < 256; l++) {
                    int j = seed.nextInt(256 - l) + l;
                    int k = p[l];
                    p[l] = p[j];
                    p[j] = k;
                    p[l + 256] = p[l];
                }
            }

            private static int fastFloor(double value) {
                return value > 0.0 ? (int) value : (int) value - 1;
            }

            private static double dot(int[] gradient, double x, double z) {
                return gradient[0] * x + gradient[1] * z;
            }

            double getValue(double xin, double zin) {
                double d3 = 0.5 * (SQRT3 - 1.0);
                double d4 = (xin + zin) * d3;
                int i = fastFloor(xin + d4);
                int j = fastFloor(zin + d4);
                double d5 = (3.0 - SQRT3) / 6.0;
                double d6 = (i + j) * d5;
                double d7 = i - d6;
                double d8 = j - d6;
                double d9 = xin - d7;
                double d10 = zin - d8;
                int k;
                int l;
                if (d9 > d10) {
                    k = 1;
                    l = 0;
                } else {
                    k = 0;
                    l = 1;
                }
                double d11 = d9 - k + d5;
                double d12 = d10 - l + d5;
                double d13 = d9 - 1.0 + 2.0 * d5;
                double d14 = d10 - 1.0 + 2.0 * d5;
                int i1 = i & 255;
                int j1 = j & 255;
                int k1 = p[i1 + p[j1]] % 12;
                int l1 = p[i1 + k + p[j1 + l]] % 12;
                int i2 = p[i1 + 1 + p[j1 + 1]] % 12;
                double d15 = 0.5 - d9 * d9 - d10 * d10;
                double d0;
                if (d15 < 0.0) {
                    d0 = 0.0;
                } else {
                    d15 *= d15;
                    d0 = d15 * d15 * dot(GRAD3[k1], d9, d10);
                }
                double d16 = 0.5 - d11 * d11 - d12 * d12;
                double d1;
                if (d16 < 0.0) {
                    d1 = 0.0;
                } else {
                    d16 *= d16;
                    d1 = d16 * d16 * dot(GRAD3[l1], d11, d12);
                }
                double d17 = 0.5 - d13 * d13 - d14 * d14;
                double d2;
                if (d17 < 0.0) {
                    d2 = 0.0;
                } else {
                    d17 *= d17;
                    d2 = d17 * d17 * dot(GRAD3[i2], d13, d14);
                }
                return 70.0 * (d0 + d1 + d2);
            }
        }
    }
}
