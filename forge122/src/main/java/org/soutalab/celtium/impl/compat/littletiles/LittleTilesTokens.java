package org.soutalab.celtium.impl.compat.littletiles;

import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;

/**
 * The bare {@link RenderChunk} tokens that let LittleTiles' own build machinery run under
 * Facet (form A, COMPAT-LT-FORMA-IMPL-2026-11-30). LT's {@code RenderingThread} derives a
 * render chunk from the view frustum and refuses to build a tile entity's buffer cache
 * without one; Facet's replacement keeps no chunks in the frustum, so the redirect in
 * {@code LittleTilesRenderingThreadMixin} hands LT one of these tokens instead. The token
 * is used by LT only as a map key, a completion handle and (outside the OptiFine branch,
 * which never runs under Facet) a position source - it is never compiled or uploaded.
 *
 * <p>Two constructor facts shape this class (both read from the merged SRG jar's
 * bytecode): the {@code RenderChunk} constructor creates a {@code VertexBuffer} per layer,
 * which calls GL, and it initialises the needs-update flag to {@code true}. Tokens are
 * therefore created <b>only on the render thread</b> by the terrain adapter, positioned at
 * their section origin, and immediately set not-needing-update (a token left needing an
 * update would sit in LT's queued-chunk list forever: its consumer only removes chunks
 * that no longer need one). The mixin's redirect is a pure lookup and never creates.
 */
public final class LittleTilesTokens {

    private static final Map<BlockPos, RenderChunk> TOKENS = new HashMap<>();

    private LittleTilesTokens() {
    }

    /** The token for the 16&sup3; section containing {@code pos}, or null when none exists yet. */
    public static RenderChunk tokenFor(BlockPos pos) {
        return TOKENS.get(new BlockPos(pos.getX() & ~15, pos.getY() & ~15, pos.getZ() & ~15));
    }

    /**
     * Creates (or returns) the token for the section with origin ({@code sx*16},
     * {@code sy*16}, {@code sz*16}). Render thread only: the constructor allocates GL
     * vertex buffers.
     */
    public static RenderChunk ensureToken(World world, RenderGlobal renderGlobal,
                                          int sx, int sy, int sz) {
        BlockPos origin = new BlockPos(sx << 4, sy << 4, sz << 4);
        RenderChunk token = TOKENS.get(origin);
        if (token == null) {
            token = new RenderChunk(world, renderGlobal, 0);
            token.setPosition(origin.getX(), origin.getY(), origin.getZ());
            token.setNeedsUpdate(false);
            TOKENS.put(origin, token);
        }
        return token;
    }

    /** Drops every token, releasing its GL buffers. Called on world change. */
    public static void clear() {
        for (RenderChunk token : TOKENS.values()) {
            token.deleteGlResources();
        }
        TOKENS.clear();
    }
}
