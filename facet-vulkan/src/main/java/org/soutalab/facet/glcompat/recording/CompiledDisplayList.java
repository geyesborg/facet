package org.soutalab.facet.glcompat.recording;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.recording.commands.DisplayListCommand;
import org.soutalab.facet.glcompat.recording.commands.IndexedDrawBatch;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;

import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAddress;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memFree;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Represents a compiled display list.
 *
 * <p>Contains commands serialized to a direct ByteBuffer for off-heap storage,
 * with complex objects (TexImage2DCmd, TexSubImage2DCmd, BatchedIndexedDrawCmd) stored separately.
 *
 * <p>The ownedVbos array contains VBOs that are referenced by DrawRange commands.
 * The indexedBatches list holds the shared VAO/VBO/EBO triples that baked indexed
 * draws (BatchedIndexedDrawCmd placeholders) replay against.
 */
public final class CompiledDisplayList {
    /**
     * Empty display list singleton. Per OpenGL spec, an empty list is still valid.
     * This instance does nothing when rendered and is never deleted (shared singleton).
     */
    public static final CompiledDisplayList EMPTY = new CompiledDisplayList(null, null, null, Collections.emptyList(), null);

    private final ByteBuffer commandBuffer;     // Off-heap command storage, must be freed
    private final Object[] complexObjects;      // Complex commands (TexImage2D, etc.)
    private final DisplayListVBO ownedVbos;     // GPU resources referenced by index
    private final List<IndexedDrawBatch> indexedBatches; // Shared VAO/VBO/EBO triples per layout group
    private GLContextState compileCtx;

    public CompiledDisplayList(ByteBuffer commandBuffer, Object[] complexObjects, DisplayListVBO ownedVbos, List<IndexedDrawBatch> indexedBatches, GLContextState compileCtx) {
        this.commandBuffer = commandBuffer;
        // Snapshot both tables at the boundary: render() replays the
        // complex objects by index and delete() releases exactly the
        // batches and commands held here, so a producer or holder
        // mutating a retained array/list would move replay and skip
        // cleanup. Null stays null (EMPTY and the null checks in
        // render/delete rely on it).
        this.complexObjects = complexObjects == null ? null : complexObjects.clone();
        this.ownedVbos = ownedVbos;
        this.indexedBatches = indexedBatches == null ? null : List.copyOf(indexedBatches);
        this.compileCtx = compileCtx;
    }

    /**
     * A recorded vertex array bind only names a valid array while the list replays in the
     * context it was compiled in; a list compiled during the splash screen would otherwise
     * bind an array name that belongs to another context.
     */
    boolean replaysVertexArrayBind(int vao) {
        return vao == 0 || compileCtx == GLStateManager.ctx();
    }

    /**
     * Render this display list by executing all commands.
     */
    public void render() {
        if (commandBuffer != null && commandBuffer.limit() > 0) {
            CommandBufferExecutor.execute(commandBuffer, complexObjects, ownedVbos, this);
        }
    }

    /**
     * Delete all resources held by this display list.
     */
    public void delete() {
        // Delete complex objects that hold resources
        if (complexObjects != null) {
            for (Object obj : complexObjects) {
                if (obj instanceof DisplayListCommand cmd) {
                    cmd.delete();
                }
            }
        }

        if (ownedVbos != null) {
            ownedVbos.delete();
        }

        // Release shared (VAO, VBO, EBO) triples from IndexedDrawBatchBuilder.
        if (indexedBatches != null) {
            for (IndexedDrawBatch batch : indexedBatches) {
                batch.delete();
            }
        }

        // Free the command buffer (off-heap memory)
        if (commandBuffer != null) {
            memFree(commandBuffer);
        }
        compileCtx = null;
    }

    /**
     * Get the command buffer for debugging/inspection.
     */
    public ByteBuffer getCommandBuffer() {
        return commandBuffer;
    }

    /**
     * Get complex objects for inlining into another display list (nested lists).
     * A copy: the held array is what render() replays and delete() releases.
     */
    public Object[] getComplexObjects() {
        return complexObjects == null ? null : complexObjects.clone();
    }

    public DisplayListVBO getOwnedVbos() {
        return ownedVbos;
    }

    public List<IndexedDrawBatch> getIndexedBatches() {
        return indexedBatches;
    }

    /**
     * Get counts of each command type in the buffer.
     * Used for testing to verify optimization results.
     */
    public Int2IntMap getCommandCounts() {
        final Int2IntMap counts = new Int2IntOpenHashMap();
        if (commandBuffer == null || commandBuffer.limit() == 0) {
            return counts;
        }
        long ptr = memAddress(commandBuffer);
        final long end = ptr + commandBuffer.limit();
        while (ptr < end) {
            final int cmd = memGetInt(ptr);
            counts.put(cmd, counts.get(cmd) + 1);
            ptr += GLCommand.getCommandSize(cmd, ptr);
        }
        return counts;
    }

    /**
     * Get the sequence of command opcodes in order.
     * Used for testing to verify command ordering.
     */
    public IntList getCommandOpcodes() {
        final IntList opcodes = new IntArrayList();
        if (commandBuffer == null || commandBuffer.limit() == 0) {
            return opcodes;
        }
        long ptr = memAddress(commandBuffer);
        final long end = ptr + commandBuffer.limit();
        while (ptr < end) {
            final int cmd = memGetInt(ptr);
            opcodes.add(cmd);
            ptr += GLCommand.getCommandSize(cmd, ptr);
        }
        return opcodes;
    }

    @Override
    public String toString() {
        return DisplayListManager.getCompiledDisplayListString(0, this, null);
    }
}
