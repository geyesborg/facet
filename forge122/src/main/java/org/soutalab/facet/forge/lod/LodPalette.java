package org.soutalab.facet.forge.lod;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.soutalab.facet.core.lod.LodQuad;

import java.util.Arrays;

/**
 * Lane 4 material palette (DESIGN-LANE4 §2.3, §3.3, §7.2 #2): maps Minecraft {@link IBlockState}s
 * (and pure-Java test material IDs) to compact 16-bit {@code materialId}s carrying precomputed
 * average RGB color, alpha, span flags, and {@link LodQuad} material class.
 * <p>
 * Rules from §3.3:
 * <ul>
 *   <li>Opaque full blocks (stone, dirt, grass, sand, logs, etc.) &rarr; opaque stream.</li>
 *   <li>Leaves &rarr; opaque solid ({@code FLAG_LEAF}, consistent with {@code NativeLeafCulling.SOLID}).</li>
 *   <li>Non-full decorative blocks (tall grass, flowers, torches, fences) &rarr; excluded from
 *       geometry ({@code materialId == 0}), while emissive light still propagates via the column.</li>
 *   <li>Water / ice / stained glass &rarr; translucent stream separated from opaque floor.</li>
 * </ul>
 */
public final class LodPalette {

    public static final int AIR_ID = 0;
    public static final int MAX_MATERIALS = 65535;

    public record Entry(
            int materialId,
            int rgb24,
            int alpha6,
            int spanFlags,
            int materialClass,
            boolean usesBiomeTint) {

        public int r() {
            return (rgb24 >>> 16) & 0xFF;
        }

        public int g() {
            return (rgb24 >>> 8) & 0xFF;
        }

        public int b() {
            return rgb24 & 0xFF;
        }
    }

    private Entry[] entries = new Entry[256];
    private int count = 1; // 0 is reserved for air / excluded decoration
    private final Reference2IntOpenHashMap<IBlockState> stateToId = new Reference2IntOpenHashMap<>();
    private int unresolvedCount;
    private int resolvedCount;

    public LodPalette() {
        stateToId.defaultReturnValue(-1);
        entries[0] = new Entry(0, 0, 0, 0, LodQuad.MATERIAL_SOLID, false);
    }

    /**
     * Registers a synthetic material entry directly (used by unit tests and offline tools).
     * <p>
     * {@code spanFlags} must fit the 9-bit flag field of a {@link ColumnarSpan} and
     * {@code materialClass} the 8-bit class field of a {@link LodQuad}; wider values would
     * be masked downstream and alias a different material, so they are refused. When the
     * palette is full this returns {@link #AIR_ID} (excluded, like decoration) instead of
     * aliasing material 1; a tuple already registered still resolves through
     * {@link #findOrRegisterSynthetic} at the cap.
     */
    public synchronized int registerSynthetic(int rgb24, int alpha6, int spanFlags,
                                              int materialClass, boolean usesBiomeTint) {
        if (spanFlags < 0 || spanFlags > 0x1FF) {
            throw new IllegalArgumentException(
                    "spanFlags = " + spanFlags + " is outside 0..511");
        }
        if (materialClass < 0 || materialClass > 0xFF) {
            throw new IllegalArgumentException(
                    "materialClass = " + materialClass + " is outside 0..255");
        }
        int id = count;
        if (id >= MAX_MATERIALS) {
            return AIR_ID;
        }
        if (id >= entries.length) {
            entries = Arrays.copyOf(entries, Math.min(MAX_MATERIALS + 1, entries.length * 2));
        }
        entries[id] = new Entry(id, rgb24 & 0xFFFFFF, Math.max(0, Math.min(LodQuad.MAX_ALPHA_6, alpha6)),
                spanFlags, materialClass, usesBiomeTint);
        count++;
        return id;
    }

    /**
     * The entry for a registered {@code materialId} ({@link #AIR_ID} is the air entry).
     * An id this palette never registered — negative, at/past {@link #size()}, or left
     * over from before {@link #clearBlockStates()} — is refused instead of silently
     * returning the air entry: the span carrying such an id keeps the bogus id, so
     * aliasing it to air here would render a desynced material as black/air with no
     * signal that the palette and the spans disagree.
     */
    public Entry entry(int materialId) {
        if (materialId < 0 || materialId >= count) {
            throw new IllegalArgumentException(
                    "materialId = " + materialId + " is outside 0.." + (count - 1)
                            + " (palette size " + count + ")");
        }
        return entries[materialId];
    }

    /** A copy of entries {@code 1..size()-1} in registration order (for .flod persistence). */
    public synchronized java.util.List<Entry> snapshotEntries() {
        java.util.List<Entry> out = new java.util.ArrayList<>(Math.max(0, count - 1));
        for (int i = 1; i < count; i++) {
            out.add(entries[i]);
        }
        return out;
    }

    /**
     * Returns the existing entry with identical attributes, or registers it as a new entry.
     * Used when restoring a persisted palette snapshot into a palette whose registration
     * order differs (DIAG-LANE4 seat #5): identity is the attribute tuple, never the raw id.
     */
    public synchronized int findOrRegisterSynthetic(int rgb24, int alpha6, int spanFlags,
                                                    int materialClass, boolean usesBiomeTint) {
        int rgb = rgb24 & 0xFFFFFF;
        int alpha = Math.max(0, Math.min(LodQuad.MAX_ALPHA_6, alpha6));
        for (int i = 1; i < count; i++) {
            Entry e = entries[i];
            if (e.rgb24() == rgb && e.alpha6() == alpha && e.spanFlags() == spanFlags
                    && e.materialClass() == materialClass && e.usesBiomeTint() == usesBiomeTint) {
                return e.materialId();
            }
        }
        return registerSynthetic(rgb, alpha, spanFlags, materialClass, usesBiomeTint);
    }

    public int size() {
        return count;
    }

    public int resolvedCount() {
        return resolvedCount;
    }

    public int unresolvedCount() {
        return unresolvedCount;
    }

    /** Clears cached Minecraft block-state mappings (e.g. on resource pack reload). */
    public synchronized void clearBlockStates() {
        stateToId.clear();
        // Drop the stale entries too, not just the count: ids from before the clear
        // must not resolve (entry() refuses them) and up to MAX_MATERIALS entries
        // must not stay retained behind a size-1 palette.
        Arrays.fill(entries, 1, count, null);
        count = 1;
        resolvedCount = 0;
        unresolvedCount = 0;
    }

    /**
     * Resolves a Minecraft {@link IBlockState} to its Lane 4 {@code materialId}, returning
     * {@link #AIR_ID} (0) for air and excluded non-full decorative blocks (§3.3).
     */
    public int idForState(IBlockState state, IBlockAccess world, BlockPos pos) {
        if (state == null) {
            return AIR_ID;
        }
        int cached = stateToId.getInt(state);
        if (cached >= 0) {
            return cached;
        }
        return resolveAndRegister(state, world, pos);
    }

    private synchronized int resolveAndRegister(IBlockState state, IBlockAccess world, BlockPos pos) {
        int existing = stateToId.getInt(state);
        if (existing >= 0) {
            return existing;
        }

        Block block = state.getBlock();
        Material mat = state.getMaterial();
        if (mat == Material.AIR || block == Blocks.AIR) {
            stateToId.put(state, AIR_ID);
            return AIR_ID;
        }

        boolean isWater = mat == Material.WATER || block == Blocks.WATER || block == Blocks.FLOWING_WATER;
        boolean isLava = mat == Material.LAVA || block == Blocks.LAVA || block == Blocks.FLOWING_LAVA;
        boolean isLeaf = mat == Material.LEAVES;

        // Non-full decorative blocks (tall grass, flowers, torches, rails, fences) are excluded (§3.3)
        if (!isWater && !isLava && !isLeaf && !state.isFullCube() && mat != Material.ICE && mat != Material.GLASS) {
            stateToId.put(state, AIR_ID);
            return AIR_ID;
        }

        int spanFlags = 0;
        int alpha6 = LodQuad.MAX_ALPHA_6;
        int matClass = LodQuad.MATERIAL_SOLID;
        boolean usesTint = false;

        if (isWater) {
            spanFlags |= ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT;
            alpha6 = 46; // ~0.73 alpha before depth absorption
            matClass = LodQuad.MATERIAL_WATER;
            usesTint = true;
        } else if (mat == Material.ICE || (block.getRenderLayer() == BlockRenderLayer.TRANSLUCENT && !isLava)) {
            spanFlags |= ColumnarSpan.FLAG_TRANSLUCENT;
            alpha6 = 48;
            matClass = mat == Material.ICE ? LodQuad.MATERIAL_SNOW_ICE : LodQuad.MATERIAL_SOLID;
        } else if (isLeaf) {
            spanFlags |= ColumnarSpan.FLAG_LEAF;
            matClass = LodQuad.MATERIAL_FOLIAGE;
            usesTint = true;
        } else if (block == Blocks.GRASS) {
            matClass = LodQuad.MATERIAL_GRASS;
            usesTint = true;
        } else if (mat == Material.SNOW || mat == Material.CRAFTED_SNOW || mat == Material.PACKED_ICE) {
            matClass = LodQuad.MATERIAL_SNOW_ICE;
        } else if (mat == Material.SAND || mat == Material.ROCK) {
            matClass = LodQuad.MATERIAL_SAND_STONE;
        }

        int lightVal = 0;
        try {
            lightVal = state.getLightValue();
        } catch (Throwable ignored) {
            lightVal = 0;
        }
        if (isLava || lightVal >= 8) {
            spanFlags |= ColumnarSpan.FLAG_EMISSIVE;
            matClass = LodQuad.MATERIAL_EMISSIVE;
        }

        int rgb = resolveAverageRgb(state, world, pos, isWater, isLava, isLeaf, block);
        int id = registerSynthetic(rgb, alpha6, spanFlags, matClass, usesTint);
        stateToId.put(state, id);
        return id;
    }

    private int resolveAverageRgb(IBlockState state, IBlockAccess world, BlockPos pos,
                                  boolean isWater, boolean isLava, boolean isLeaf, Block block) {
        if (isWater) {
            resolvedCount++;
            return 0x2F66B8;
        }
        if (isLava) {
            resolvedCount++;
            return 0xE65A17;
        }
        if (block == Blocks.GRASS) {
            resolvedCount++;
            return 0x7BA64A;
        }
        if (isLeaf) {
            resolvedCount++;
            return 0x4E7A34;
        }
        try {
            MapColor mc = world != null && pos != null
                    ? state.getMapColor(world, pos)
                    : state.getBlock().getMapColor(state, world, pos);
            if (mc != null && mc.colorValue != 0) {
                resolvedCount++;
                return mc.colorValue & 0xFFFFFF;
            }
        } catch (Throwable ignored) {
            // Fall through to unresolved fallback
        }
        unresolvedCount++;
        return 0x7F7F7F;
    }
}
