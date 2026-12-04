/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import com.rustvulkan.mixin.ContainerRenderInfoAccessor;
import com.rustvulkan.mixin.RenderGlobalAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

/**
 * {@code RenderGlobal.renderEntities} walks every visible render section twice a
 * frame (tens of thousands at high render distances) to find the few that hold
 * entities or tile entities. This index inverts that: a grid centred on the view
 * entity maps each section to its position in {@code renderInfos} — rebuilt only
 * when vanilla rebuilds the list (camera movement, chunk changes) — and each frame
 * the loaded entities and tile entities mark their sections' positions in two bit
 * sets. The loops then iterate set bits, i.e. only occupied sections, in the
 * original order, so their flow is unchanged while the per-frame cost scales
 * with entity counts instead of the visible area. Entity {@code chunkCoordX/Y/Z}
 * are exactly the fields {@code Chunk.addEntity} maintains. Sections outside the
 * grid are always included (over-inclusive is safe).
 */
public final class EntitySectionIndex {

    private static int baseX;
    private static int baseZ;
    private static int width;

    /** The {@code renderInfos} the slot grid was built from, and its identity check. */
    private static List<?> infos = java.util.Collections.emptyList();
    private static int builtSize = -1;
    private static Object builtFirst;
    private static Object builtLast;
    private static int builtBaseX;
    private static int builtBaseZ;
    private static int builtWidth;

    /** Grid cell → {@code renderInfos} index + 1 (0: section not visible). */
    private static int[] slot = new int[0];
    /** {@code renderInfos} indices outside the grid: always included. */
    private static int[] outside = new int[16];
    private static int outsideCount;

    private static long[] entityBits = new long[0];
    /** Inputs the tile bits were last computed from. */
    private static Object tilesWorld;
    private static int tilesCount;
    private static Object tilesLast;
    private static long[] tileBits = new long[0];

    private static final Occupied ENTITIES = new Occupied(true);
    private static final Occupied TILES = new Occupied(false);

    private EntitySectionIndex() {
    }

    public static void refresh(RenderGlobal renderGlobal) {
        Minecraft mc = Minecraft.getMinecraft();
        WorldClient world = mc.world;
        Entity view = mc.getRenderViewEntity() != null ? mc.getRenderViewEntity() : mc.player;
        List<?> renderInfos = ((RenderGlobalAccessor) renderGlobal).rvRenderInfos();
        infos = renderInfos != null ? renderInfos : java.util.Collections.emptyList();
        int n = infos.size();
        int words = (n >> 6) + 1;
        if (entityBits.length < words) {
            entityBits = new long[words + (words >> 1)];
            tileBits = new long[entityBits.length];
            tilesWorld = null; // fresh arrays: recompute the tile bits
        }
        if (world == null || view == null || renderInfos == null) {
            // Nothing to index: every section passes, degrading to the unfiltered list.
            width = 0;
            Arrays.fill(entityBits, 0, words, -1L);
            Arrays.fill(tileBits, 0, words, -1L);
            tilesWorld = null;
            ENTITIES.reset();
            TILES.reset();
            return;
        }
        int radius = Math.max(TileEntityLists.searchRadius(), mc.gameSettings.renderDistanceChunks) + 2;
        width = 2 * radius;
        baseX = view.chunkCoordX - radius;
        baseZ = view.chunkCoordZ - radius;
        boolean rebuilt = stale(n);
        if (rebuilt) {
            rebuild(n);
        }
        Arrays.fill(entityBits, 0, words, 0L);
        for (int i = 0; i < outsideCount; i++) {
            int index = outside[i];
            entityBits[index >> 6] |= 1L << index;
        }
        for (Entity entity : world.loadedEntityList) {
            mark(entityBits, entity.chunkCoordX, entity.chunkCoordY, entity.chunkCoordZ);
        }
        // Tile entities don't move: their bits only change with the slot grid or the
        // loaded list (size or last element — additions append, removals shrink it).
        List<TileEntity> tiles = world.loadedTileEntityList;
        int tileCount = tiles.size();
        Object lastTile = tileCount > 0 ? tiles.get(tileCount - 1) : null;
        if (rebuilt || world != tilesWorld || tileCount != tilesCount || lastTile != tilesLast) {
            Arrays.fill(tileBits, 0, words, 0L);
            for (int i = 0; i < outsideCount; i++) {
                int index = outside[i];
                tileBits[index >> 6] |= 1L << index;
            }
            for (TileEntity tile : tiles) {
                BlockPos pos = tile.getPos();
                mark(tileBits, pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
            }
            tilesWorld = world;
            tilesCount = tileCount;
            tilesLast = lastTile;
        }
        ENTITIES.reset();
        TILES.reset();
    }

    /** Whether the slot grid no longer describes {@code renderInfos}: vanilla
     * replaces the list when it rebuilds it, and the grid moves with the view. */
    private static boolean stale(int n) {
        return infos != null && (n != builtSize || builtBaseX != baseX || builtBaseZ != baseZ || builtWidth != width
                || n > 0 && (infos.get(0) != builtFirst || infos.get(n - 1) != builtLast));
    }

    private static void rebuild(int n) {
        int cells = width * width * 16;
        if (slot.length < cells) {
            slot = new int[cells];
        } else {
            Arrays.fill(slot, 0, cells, 0);
        }
        outsideCount = 0;
        for (int i = 0; i < n; i++) {
            BlockPos pos = ((ContainerRenderInfoAccessor) infos.get(i)).rvRenderChunk().getPosition();
            int cell = cell(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
            if (cell < 0) {
                if (outsideCount == outside.length) {
                    outside = Arrays.copyOf(outside, outsideCount * 2);
                }
                outside[outsideCount++] = i;
            } else {
                slot[cell] = i + 1;
            }
        }
        builtSize = n;
        builtFirst = n > 0 ? infos.get(0) : null;
        builtLast = n > 0 ? infos.get(n - 1) : null;
        builtBaseX = baseX;
        builtBaseZ = baseZ;
        builtWidth = width;
    }

    /** The grid cell of a section, or -1 outside the grid. */
    private static int cell(int chunkX, int sectionY, int chunkZ) {
        int dx = chunkX - baseX;
        int dz = chunkZ - baseZ;
        if (dx < 0 || dz < 0 || dx >= width || dz >= width || sectionY < 0 || sectionY > 15) {
            return -1;
        }
        return (dx * 16 + sectionY) * width + dz;
    }

    private static void mark(long[] bits, int chunkX, int sectionY, int chunkZ) {
        int cell = cell(chunkX, sectionY, chunkZ);
        int index = cell < 0 ? 0 : slot[cell] - 1;
        if (index >= 0 && cell >= 0) {
            bits[index >> 6] |= 1L << index;
        }
    }

    /** {@code renderInfos} restricted to sections holding entities, original order. */
    public static List<?> entityInfos() {
        return ENTITIES;
    }

    /** {@code renderInfos} restricted to sections holding loaded tile entities. */
    public static List<?> tileInfos() {
        return TILES;
    }

    /** The section's compiled chunk, or {@code DUMMY} (empty tile list) when it
     * provably holds no loaded tile entities. Sections outside the grid take the
     * vanilla path unchanged. */
    public static CompiledChunk tileCompiled(RenderChunk chunk) {
        BlockPos pos = chunk.getPosition();
        int cell = width == 0 ? -1 : cell(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if (cell >= 0) {
            int index = slot[cell] - 1;
            if (index < 0 || (tileBits[index >> 6] & 1L << index) == 0) {
                return CompiledChunk.DUMMY;
            }
        }
        return chunk.getCompiledChunk();
    }

    /** The set bits of one bit set as a read-only list over {@code renderInfos}. */
    private static final class Occupied extends AbstractList<Object> {
        private final boolean entities;
        private int size = -1;

        Occupied(boolean entities) {
            this.entities = entities;
        }

        void reset() {
            size = -1;
        }

        private long[] bits() {
            return entities ? entityBits : tileBits;
        }

        private int limit() {
            return infos.size();
        }

        private int nextSet(int from) {
            long[] bits = bits();
            int n = limit();
            if (from >= n) {
                return -1;
            }
            int word = from >> 6;
            long w = bits[word] & (-1L << from);
            while (true) {
                if (w != 0) {
                    int index = (word << 6) + Long.numberOfTrailingZeros(w);
                    return index < n ? index : -1;
                }
                if (++word > (n - 1) >> 6) {
                    return -1;
                }
                w = bits[word];
            }
        }

        @Override
        public Iterator<Object> iterator() {
            return new Iterator<>() {
                private int at = nextSet(0);

                @Override
                public boolean hasNext() {
                    return at >= 0;
                }

                @Override
                public Object next() {
                    if (at < 0) {
                        throw new NoSuchElementException();
                    }
                    Object info = infos.get(at);
                    at = nextSet(at + 1);
                    return info;
                }
            };
        }

        @Override
        public Object get(int index) {
            int at = nextSet(0);
            for (int i = 0; i < index && at >= 0; i++) {
                at = nextSet(at + 1);
            }
            if (index < 0 || at < 0) {
                throw new IndexOutOfBoundsException(String.valueOf(index));
            }
            return infos.get(at);
        }

        @Override
        public int size() {
            if (size < 0) {
                long[] bits = bits();
                int n = limit();
                int count = 0;
                for (int word = 0; word <= (n - 1) >> 6 && n > 0; word++) {
                    long w = bits[word];
                    if ((word + 1) << 6 > n) {
                        w &= (1L << (n & 63)) - 1;
                    }
                    count += Long.bitCount(w);
                }
                size = count;
            }
            return size;
        }
    }
}
