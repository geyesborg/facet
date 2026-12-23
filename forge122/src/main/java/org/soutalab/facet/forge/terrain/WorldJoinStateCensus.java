package org.soutalab.facet.forge.terrain;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;

import java.util.Locale;

/**
 * Issue #1878 U4 instrument: the join-relative census of the save's
 * in-memory / surrounding state.
 *
 * <p>The disc2182 reproduction and every later accumulated-save leg pinned
 * the same on-disk save (level.dat / region / playerdata sha256 identical
 * pre and post in every staging record), yet the one run that reproduced
 * DEVICE_LOST joined at a different place than the whole non-reproducing
 * series: disc2182 logged in at (-253.4, 112.5, 794.4) with entity id 108,
 * while leg2267 / leg2267s / leg2276x / leg2285 (PREREG-1878-S1) all logged
 * in at (-25.5, 82.0, 231.5). The disk state was held constant; the
 * in-memory state at join - player position and the chunk / entity /
 * tile-entity neighbourhood that position loads - was never recorded as a
 * census, only as a single log line nobody compared. U4 is exactly that
 * gap, and this census closes it: while the switch is on, it emits one
 * {@code FACET_WORLDSTATE_CENSUS} line at each pre-registered join-relative
 * mark (join+0 s at the first poll, join+10 s - the disc2182 loss interval -
 * and join+30 s, the burst window's close), so a future reproducing or
 * non-reproducing leg's U4 pole is a set of comparable lines, not a log
 * line recovered by grep after the fact.
 *
 * <p>Opt-in only, through {@code -Dfacet.1878.worldStateCensus=true}
 * (registered in FacetDebugFlags): the snapshot reads list sizes and the
 * player position on the client thread a few times per join, which is
 * cheap, but a census no leg asked for still does not run. Marks are
 * emitted at most once each, in order, from
 * {@link FacetTerrainDriver#setupTerrain}'s per-frame seat; the world-set
 * seat ({@link FacetTerrainDriver#setWorld}) re-arms the schedule. No
 * string is built except on a mark frame.
 */
public final class WorldJoinStateCensus {

    /** Whether the census runs: read once at class load; a launch argument, not a toggle. */
    public static final boolean ENABLED =
            censusEnabled(System.getProperty("facet.1878.worldStateCensus"));

    /**
     * The opt-in parse, through the shared switch grammar with an off default:
     * {@code 1} and {@code true} (any case, ASCII-padded) arm the census - the
     * spellings legs arm instruments with - while absent, {@code 0}/{@code false}
     * and unrecognised values leave it off. The previous exact-{@code "true"}
     * read silently kept the census off for {@code =1}, so a leg could run
     * believing the U4 pole was recorded when no census line was ever emitted.
     */
    static boolean censusEnabled(String raw) {
        return org.soutalab.facet.core.DebugProps.parse(raw, false);
    }

    /** Join-relative emission marks (ms): join, the disc2182 loss interval, the burst window close. */
    static final long[] MARK_MS = {0L, 10_000L, 30_000L};

    /** Mark labels, parallel to {@link #MARK_MS}. */
    static final String[] MARK_LABELS = {"join+0s", "join+10s", "join+30s"};

    private static long joinMillis = -1L;
    private static int emittedMask;

    private WorldJoinStateCensus() {
    }

    /** Re-arms the schedule at the terrain driver's world-set seat. */
    public static void onWorldSet(WorldClient world) {
        if (!ENABLED) {
            return;
        }
        joinMillis = world == null ? -1L : System.currentTimeMillis();
        emittedMask = 0;
    }

    /** Per-frame poll from the terrain driver's setup seat; emits at most one due mark. */
    public static void poll(WorldClient world) {
        if (!ENABLED || world == null || joinMillis < 0L) {
            return;
        }
        long elapsedMs = System.currentTimeMillis() - joinMillis;
        int mark = dueMark(elapsedMs, emittedMask);
        if (mark < 0) {
            return;
        }
        emittedMask |= 1 << mark;
        System.out.println("[Facet] " + snapshotLine(mark, elapsedMs, world));
    }

    /** The first mark whose time has come and that has not been emitted yet, or -1. */
    static int dueMark(long elapsedMs, int emittedMask) {
        for (int i = 0; i < MARK_MS.length; i++) {
            if (elapsedMs >= MARK_MS[i] && (emittedMask & (1 << i)) == 0) {
                return i;
            }
        }
        return -1;
    }

    private static String snapshotLine(int mark, long elapsedMs, WorldClient world) {
        EntityPlayerSP player = Minecraft.getMinecraft().player;
        double x = player == null ? Double.NaN : player.posX;
        double y = player == null ? Double.NaN : player.posY;
        double z = player == null ? Double.NaN : player.posZ;
        int entityId = player == null ? -1 : player.getEntityId();
        int dimension = world.provider == null ? Integer.MIN_VALUE : world.provider.getDimension();
        int loadedChunks = -1;
        if (world.getChunkProvider() instanceof org.soutalab.facet.forge.mixin.core.terrain.ChunkProviderClientAccessor accessor) {
            loadedChunks = accessor.celeritas$getLoadedChunks().size();
        }
        return formatLine(mark, elapsedMs, x, y, z, entityId, dimension, loadedChunks,
                world.loadedEntityList.size(), world.loadedTileEntityList.size(),
                world.playerEntities.size(), world.getWorldTime());
    }

    /** The one line format; pure so the format and the mark schedule stay unit-testable. */
    static String formatLine(int mark, long elapsedMs, double x, double y, double z,
                             int entityId, int dimension, int loadedChunks,
                             int entities, int tileEntities, int playerEntities, long worldTime) {
        return String.format(Locale.ROOT,
                "FACET_WORLDSTATE_CENSUS mark=%s elapsedMs=%d pos=(%.1f, %.1f, %.1f) "
                        + "entityId=%d dimension=%d loadedChunks=%d entities=%d "
                        + "tileEntities=%d playerEntities=%d worldTime=%d",
                MARK_LABELS[mark], elapsedMs, x, y, z, entityId, dimension, loadedChunks,
                entities, tileEntities, playerEntities, worldTime);
    }
}
