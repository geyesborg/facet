package org.soutalab.celtium.impl.compat.littletiles;

import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.soutalab.celtium.forge.terrain.AtlasSpriteIndex;
import org.soutalab.celtium.forge.terrain.LittleTilesBlockConverter;
import org.soutalab.celtium.forge.terrain.MeshBuffers;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The terrain driver's LittleTiles seat (form A, COMPAT-LT-FORMA-IMPL-2026-11-30): when a
 * section is scheduled, the LT tile entities inside it are triggered through their own
 * public entry ({@code updateQuadCache}) with a token prepared by {@link LittleTilesTokens};
 * when the section's build drains, each tile entity's {@code LayeredRenderBufferCache}
 * bytes are converted into the same {@link MeshBuffers} by {@link LittleTilesBlockConverter};
 * and a per-tick poll over the tracked tile entities re-dirties a section whenever LT
 * replaced a cache entry (its own edit flow re-triggers its build machinery, which the
 * token redirect now lets finish) or a tracked tile entity went away.
 *
 * <p>Every LT type is reached reflectively and only after {@link #present()} confirms the
 * mod is loaded, so an installation without LittleTiles pays one cached boolean and no
 * class loading. A reflective failure disables the adapter (logged once) instead of
 * breaking terrain: the failure mode is LT structures not presenting, nothing else.
 *
 * <p>Cache bytes are copied under {@code synchronized (te.render)} - the same monitor
 * LT's own {@code ChunkBlockLayerCache.add} copies under. The cache positions are
 * section-origin relative (LT's build sets the builder translation to the negative
 * section origin of the tile entity), so consumption for the tile entity's own section
 * needs no translation.
 *
 * <p>All methods run on the render thread (the driver's call sites), which is also what
 * {@link LittleTilesTokens#ensureToken} requires.
 */
public final class LittleTilesTerrainAdapter {

    /** Receives a section coordinate triple whose LT content changed. */
    public interface DirtySink {
        void markDirty(int sx, int sy, int sz);
    }

    private static final String TE_CLASS_NAME =
            "com.creativemd.littletiles.common.tileentity.TileEntityLittleTiles";
    private static final int LT_LAYERS = 4;

    /** The probe arming property: {@code -Dceltium.debug.ltCacheProbe=1}. */
    public static final String PROBE_PROPERTY = "celtium.debug.ltCacheProbe";

    private static final boolean PROBE = parseProbe(System.getProperty(PROBE_PROPERTY));

    /**
     * The arming parse, in the shape of the tree's other debug instruments
     * (Lane1SinkTrace / SampledTexelCapture): only {@code "1"} and {@code "true"} arm.
     * This must not go back to {@code Boolean.getBoolean}: that reads the value the
     * legs actually pass ({@code =1}) as false, which is exactly how the form A
     * discriminator leg (COMPAT-LT-DISCRIM-VERDICTS-2026-11-30) ran two full runs
     * with every probe line gated off and no way to tell from the logs.
     */
    static boolean parseProbe(String raw) {
        return raw != null && (raw.equals("1") || raw.equalsIgnoreCase("true"));
    }

    private static Boolean present;
    private static boolean broken;
    private static Class<?> teClass;
    private static Field renderField;
    private static Method updateQuadCacheMethod;
    private static Method getBufferCacheMethod;
    private static Method cacheGetMethod;
    private static Method byteBufferMethod;
    private static Method lengthMethod;
    private static Method vertexCountMethod;

    /** Tile entities this adapter has triggered, by position. */
    private final Map<BlockPos, Tracked> tracked = new HashMap<>();
    private final LittleTilesBlockConverter.Stats stats = new LittleTilesBlockConverter.Stats();
    private int probeDumped;

    private static final class Tracked {
        final TileEntity te;
        final Object[] stamps = new Object[LT_LAYERS];
        /** Layers whose first filled consumption already printed its CACHE line. */
        final boolean[] cacheReported = new boolean[LT_LAYERS];
        boolean dirtySignalled;

        Tracked(TileEntity te) {
            this.te = te;
        }
    }

    /** Whether LittleTiles is loaded and the reflective surface resolved. */
    public static boolean present() {
        if (present == null) {
            boolean loaded = false;
            try {
                loaded = net.minecraftforge.fml.common.Loader.isModLoaded("littletiles");
            } catch (RuntimeException e) {
                loaded = false;
            }
            present = loaded;
        }
        return present && !broken;
    }

    private static boolean resolve() {
        if (teClass != null) {
            return !broken;
        }
        try {
            teClass = Class.forName(TE_CLASS_NAME);
            renderField = teClass.getField("render");
            updateQuadCacheMethod = teClass.getMethod("updateQuadCache", Object.class);
            Class<?> managerClass = Class.forName(
                    "com.creativemd.littletiles.client.render.world.TileEntityRenderManager");
            getBufferCacheMethod = managerClass.getMethod("getBufferCache");
            Class<?> layeredClass = Class.forName(
                    "com.creativemd.littletiles.client.render.cache.LayeredRenderBufferCache");
            cacheGetMethod = layeredClass.getMethod("get", int.class);
            Class<?> entryClass = Class.forName(
                    "com.creativemd.littletiles.client.render.cache.IRenderDataCache");
            byteBufferMethod = entryClass.getMethod("byteBuffer");
            lengthMethod = entryClass.getMethod("length");
            vertexCountMethod = entryClass.getMethod("vertexCount");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            System.out.println("[Celtium] CELTIUM_LT_DISABLED reason=" + e);
            return false;
        }
    }

    /** World changed: tokens belong to the old world and tracked tile entities are gone. */
    public void reset() {
        tracked.clear();
        LittleTilesTokens.clear();
    }

    /**
     * Triggers LT's own cache build for every LT tile entity in the section. Called when
     * the section is scheduled; LT builds asynchronously, and the drain (or a later poll
     * and rebuild) consumes whatever the cache holds.
     */
    public void triggerSection(World world, int sx, int sy, int sz) {
        if (!resolve()) {
            return;
        }
        for (TileEntity te : ltTileEntities(world, sx, sy, sz)) {
            Object token = LittleTilesTokens.ensureToken(
                    world, Minecraft.getMinecraft().renderGlobal, sx, sy, sz);
            try {
                updateQuadCacheMethod.invoke(te, token);
            } catch (ReflectiveOperationException | RuntimeException e) {
                noteBroken("trigger", e);
                return;
            }
            tracked.computeIfAbsent(te.getPos(), p -> new Tracked(te));
            if (PROBE) {
                System.out.println("[Celtium] CELTIUM_LT_TRIGGER te=" + posText(te.getPos())
                        + " section=" + sx + "," + sy + "," + sz);
            }
        }
    }

    /**
     * Appends the section's LT cache content to the draining build's buffers. Called on
     * the render thread after the section's own future completed, before upload.
     */
    public void appendTo(MeshBuffers out, World world, int sx, int sy, int sz,
                         AtlasSpriteIndex sprites) {
        if (!resolve()) {
            return;
        }
        for (TileEntity te : ltTileEntities(world, sx, sy, sz)) {
            Tracked track = tracked.computeIfAbsent(te.getPos(), p -> new Tracked(te));
            Object manager = managerOf(te);
            if (manager == null) {
                continue;
            }
            Object cache = bufferCacheOf(manager);
            if (cache == null) {
                continue;
            }
            synchronized (manager) {
                for (int layer = 0; layer < LT_LAYERS; layer++) {
                    Object entry = cacheEntry(cache, layer);
                    track.stamps[layer] = entry;
                    if (entry == null) {
                        continue;
                    }
                    int length = entryLength(entry);
                    int vertices = entryVertexCount(entry);
                    if (length <= 0 || vertices <= 0) {
                        continue;
                    }
                    ByteBuffer source = entryBytes(entry);
                    if (source == null) {
                        continue;
                    }
                    int facetLayer = LittleTilesBlockConverter.facetLayer(layer);
                    if (facetLayer < 0) {
                        continue;
                    }
                    byte[] bytes = new byte[Math.min(length, source.capacity())];
                    ByteBuffer view = source.duplicate();
                    view.position(0);
                    view.get(bytes, 0, bytes.length);
                    // The vertex count is capped by the bytes actually copied: a cache
                    // entry whose length and vertex count disagreed must degrade to
                    // fewer quads, never to an exception inside the drain.
                    int boundedVertices = Math.min(vertices,
                            bytes.length / LittleTilesBlockConverter.VERTEX_BYTES);
                    LittleTilesBlockConverter.append(ByteBuffer.wrap(bytes), boundedVertices,
                            facetLayer, 0.0f, 0.0f, 0.0f, sprites, out, stats);
                    if (PROBE) {
                        // The CACHE line's first seat is here, at first consumption: the
                        // poll seat only prints on a later identity change, so a run
                        // whose sections build once and never change (the discriminator
                        // leg's shape) produced no CACHE line at all even with the
                        // probe armed. Once per tile entity and layer is enough - the
                        // registered reading is "a filled cache was consumed".
                        if (!track.cacheReported[layer]) {
                            track.cacheReported[layer] = true;
                            System.out.println("[Celtium] CELTIUM_LT_CACHE te="
                                    + posText(te.getPos()) + " layer=" + layer
                                    + " len=" + length + " verts=" + vertices);
                        }
                        probeDump(te.getPos(), layer, length, vertices, ByteBuffer.wrap(bytes));
                    }
                }
            }
            track.dirtySignalled = false;
        }
    }

    /**
     * Re-dirties sections whose tracked tile entities changed since consumption: a cache
     * entry identity change (LT rebuilt), an invalidated tile entity, or a different tile
     * entity now sitting at the tracked position. Runs on the driver's tick boundary.
     */
    public void pollDirty(World world, DirtySink sink) {
        if (!resolve() || tracked.isEmpty()) {
            return;
        }
        List<BlockPos> untrack = null;
        for (Tracked track : tracked.values()) {
            BlockPos pos = track.te.getPos();
            int sx = pos.getX() >> 4;
            int sy = pos.getY() >> 4;
            int sz = pos.getZ() >> 4;
            if (track.te.isInvalid() || !world.isBlockLoaded(pos)
                    || world.getTileEntity(pos) != track.te) {
                sink.markDirty(sx, sy, sz);
                if (untrack == null) {
                    untrack = new ArrayList<>();
                }
                untrack.add(pos);
                continue;
            }
            if (track.dirtySignalled) {
                continue;
            }
            Object manager = managerOf(track.te);
            if (manager == null) {
                continue;
            }
            Object cache = bufferCacheOf(manager);
            if (cache == null) {
                continue;
            }
            for (int layer = 0; layer < LT_LAYERS; layer++) {
                Object entry = cacheEntry(cache, layer);
                if (entry != track.stamps[layer]) {
                    sink.markDirty(sx, sy, sz);
                    track.dirtySignalled = true;
                    if (PROBE && entry != null) {
                        int length = entryLength(entry);
                        int vertices = entryVertexCount(entry);
                        System.out.println("[Celtium] CELTIUM_LT_CACHE te=" + posText(pos)
                                + " layer=" + layer + " len=" + length + " verts=" + vertices);
                        ByteBuffer source = entryBytes(entry);
                        if (source != null && length > 0 && vertices > 0 && probeDumped < 8) {
                            byte[] bytes = new byte[Math.min(length, source.capacity())];
                            ByteBuffer view = source.duplicate();
                            view.position(0);
                            view.get(bytes, 0, bytes.length);
                            probeDump(pos, layer, length, vertices, ByteBuffer.wrap(bytes));
                        }
                    }
                    break;
                }
            }
        }
        if (untrack != null) {
            for (BlockPos pos : untrack) {
                tracked.remove(pos);
            }
        }
    }

    /** The cumulative conversion counters (quads appended, sprite misses). */
    public String census() {
        return "ltTracked=" + tracked.size() + " ltQuads=" + stats.quads
                + " ltSpriteMisses=" + stats.spriteMisses;
    }

    /**
     * The census as a fragment of the terrain driver's census line (which the
     * validation fixture surfaces as renderer debug): a leading space plus
     * {@link #census()} when LittleTiles is present, and the empty string when it
     * is not, so a run without the mod keeps its census line byte-identical.
     * This is the probe-independent reading of whether form A consumed anything:
     * before this wiring existed, {@link #census()} had no caller at all and a leg
     * could not observe the adapter's activity from any run artifact.
     * Defensive by construction - a census seat must never break the line it rides.
     */
    public String censusFragment() {
        try {
            return present() ? " " + census() : "";
        } catch (RuntimeException | Error e) {
            return "";
        }
    }

    // ---------------------------------------------------------------------------
    // Reflective LT access
    // ---------------------------------------------------------------------------

    private List<TileEntity> ltTileEntities(World world, int sx, int sy, int sz) {
        Chunk chunk = world.getChunk(sx, sz);
        List<TileEntity> out = new ArrayList<>();
        for (TileEntity te : chunk.getTileEntityMap().values()) {
            BlockPos pos = te.getPos();
            if ((pos.getY() >> 4) == sy && teClass.isInstance(te)) {
                out.add(te);
            }
        }
        return out;
    }

    private static Object managerOf(TileEntity te) {
        try {
            return renderField.get(te);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("renderField", e);
            return null;
        }
    }

    private static Object bufferCacheOf(Object manager) {
        try {
            return getBufferCacheMethod.invoke(manager);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("getBufferCache", e);
            return null;
        }
    }

    private static Object cacheEntry(Object cache, int layer) {
        try {
            return cacheGetMethod.invoke(cache, layer);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("cacheGet", e);
            return null;
        }
    }

    private static ByteBuffer entryBytes(Object entry) {
        try {
            return (ByteBuffer) byteBufferMethod.invoke(entry);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("byteBuffer", e);
            return null;
        }
    }

    private static int entryLength(Object entry) {
        try {
            return (Integer) lengthMethod.invoke(entry);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("length", e);
            return 0;
        }
    }

    private static int entryVertexCount(Object entry) {
        try {
            return (Integer) vertexCountMethod.invoke(entry);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noteBroken("vertexCount", e);
            return 0;
        }
    }

    private static void noteBroken(String seat, Exception e) {
        if (!broken) {
            broken = true;
            Throwable cause = e instanceof InvocationTargetException
                    ? ((InvocationTargetException) e).getCause() : e;
            System.out.println("[Celtium] CELTIUM_LT_DISABLED seat=" + seat + " reason=" + cause);
        }
    }

    // ---------------------------------------------------------------------------
    // Probe (celtium.debug.ltCacheProbe): the discriminator leg's readings - the raw
    // first quad of a filled cache settles the position space and the lightmap encoding.
    // TRIGGER prints at each trigger, CACHE at the first filled consumption of a
    // tile entity's layer (and again from the poll seat when LT later replaces the
    // entry), QUAD dumps the first quads of filled caches at consumption.
    // ---------------------------------------------------------------------------

    private void probeDump(BlockPos pos, int layer, int length, int vertices, ByteBuffer bytes) {
        if (probeDumped >= 8 || vertices < 4) {
            return;
        }
        probeDumped++;
        ByteBuffer in = bytes.duplicate();
        in.order(java.nio.ByteOrder.LITTLE_ENDIAN);
        StringBuilder line = new StringBuilder("[Celtium] CELTIUM_LT_QUAD te=" + posText(pos)
                + " layer=" + layer + " len=" + length + " verts=" + vertices);
        for (int c = 0; c < 4; c++) {
            int v = c * LittleTilesBlockConverter.VERTEX_BYTES;
            line.append(" c").append(c)
                    .append(" p=(").append(in.getFloat(v)).append(',').append(in.getFloat(v + 4))
                    .append(',').append(in.getFloat(v + 8)).append(')')
                    .append(" col=").append(Integer.toHexString(in.getInt(v + 12)))
                    .append(" uv=(").append(in.getFloat(v + 16)).append(',')
                    .append(in.getFloat(v + 20)).append(')')
                    .append(" lm=(").append(in.getShort(v + 24) & 0xFFFF).append(',')
                    .append(in.getShort(v + 26) & 0xFFFF).append(')');
        }
        System.out.println(line);
    }

    private static String posText(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }
}
