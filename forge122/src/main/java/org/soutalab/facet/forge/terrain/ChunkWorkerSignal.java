package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.ChunkRenderWorker;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Tells mods that watch vanilla's chunk building that a section was built.
 * <p>
 * Vanilla passes every section it builds through {@link ChunkRenderWorker#processTask}, and mods hook
 * that method to learn when terrain is ready (a world loading screen counts the calls and leaves once
 * enough sections are built). This renderer builds sections with its own scheduler, so vanilla's worker
 * never runs and such a mod waits forever. Each accepted section therefore goes through the same method
 * as a task that is already finished. Vanilla returns at once for a finished task: it builds nothing,
 * uploads nothing and logs nothing, while hooks on the method still run.
 * <p>
 * Render thread only, the thread vanilla itself uses for its immediate updates.
 */
class ChunkWorkerSignal extends ChunkRenderWorker {

    private final BuiltSection section = new BuiltSection();
    private final ChunkCompileTaskGenerator finishedTask;

    ChunkWorkerSignal() {
        super(null);
        this.finishedTask = new ChunkCompileTaskGenerator(this.section,
                ChunkCompileTaskGenerator.Type.REBUILD_CHUNK, 0.0D);
        this.finishedTask.finish();
    }

    /** Reports the section at section coordinates {@code (x, y, z)} of {@code world} as built. */
    void sectionBuilt(World world, int x, int y, int z) {
        this.section.world = world;
        this.section.origin.setPos(x << 4, y << 4, z << 4);
        try {
            processTask(this.finishedTask);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            this.section.world = null;
        }
    }

    /**
     * The section a hook reads from the task. One instance serves every signal, so a signal allocates
     * nothing, and it owns no GL buffers: the ones vanilla's constructor makes are given back at once.
     */
    private static final class BuiltSection extends RenderChunk {
        private final BlockPos.MutableBlockPos origin = new BlockPos.MutableBlockPos();
        private World world;

        BuiltSection() {
            super(null, null, 0);
            deleteGlResources();
        }

        @Override
        public BlockPos getPosition() {
            return this.origin;
        }

        @Override
        public World getWorld() {
            return this.world;
        }
    }
}
