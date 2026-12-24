package org.soutalab.facet.glcompat.backend;

import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockBufferDesc;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.BlockBinding;

/**
 * Resolves a program's named blocks to the guest buffers that feed them at one draw:
 * for each block in the translator's table order, the GL binding point the block
 * listens to, the buffer bound at that point, and the range it was bound with -
 * translated into sink buffer ids for {@code ShaderOps.setProgramBlockBuffers}.
 * <p>
 * The binding point a uniform block listens to is, in order: the point
 * {@code glUniformBlockBinding} last assigned the block's index (the program record's
 * ledger), the {@code layout(binding = ...)} point the source declared, or 0 - desktop
 * GL's own precedence. The declared point is GL state the block table carries on its
 * own field, independent of the descriptor seat the translator assigned the block: the
 * seat is the converter's private allocation and never answers a supply question. A
 * storage block has no program-side binding call wired through this executor, so its
 * point is the declared rule alone: the declared point, or 0.
 */
final class DirectGlBlockBuffers {

    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;

    /**
     * The GL binding point one block listens to, by the precedence in the class doc.
     * {@code ledgerPoint} is the program ledger's answer for the block's uniform index,
     * or a negative value when the ledger has no entry for it: binding points are
     * guest-assigned and never negative, so the negative sentinel cannot collide.
     */
    static int guestBindingPoint(BlockBinding block, int ledgerPoint) {
        if (ledgerPoint >= 0) {
            return ledgerPoint;
        }
        return block.declaredPoint() >= 0 ? block.declaredPoint() : 0;
    }

    /**
     * Resolves every block of the program against the resource store's current indexed
     * bindings. A block whose point has no buffer, or whose buffer has no bytes anywhere
     * (the sink gate cannot materialise it), resolves to handle 0: the sink reads the
     * block through its zero stand-in rather than dropping the draw.
     */
    static BlockBufferDesc[] resolve(DirectGlRecords.Program program, DirectGlResourceStore store) {
        var blocks = program.compiled.blocks();
        // Reuse the program's scratch array (prodwave26 candidate 5): the only sink
        // implementation, VulkanDirectGlSink.setProgramBlockBuffers, clones the array
        // before retaining it (BlockBufferDesc is an immutable record), and every call
        // site passes the result to that sink synchronously with no nested resolve in
        // between, so refilling the scratch cannot disturb a retained copy.
        BlockBufferDesc[] out = program.blockBuffersScratch;
        if (out == null || out.length != blocks.size()) {
            out = new BlockBufferDesc[blocks.size()];
            program.blockBuffersScratch = out;
        }
        int uniformIndex = 0;
        for (int i = 0; i < blocks.size(); i++) {
            BlockBinding block = blocks.get(i);
            boolean storage = "buffer".equals(block.storage());
            int ledgerPoint = -1;
            int target;
            if (storage) {
                target = GL_SHADER_STORAGE_BUFFER;
            } else {
                target = GL_UNIFORM_BUFFER;
                // One probe: the ledger's default return is -1, which guestBindingPoint
                // already reads as "no entry" (declared point, else 0) -- and a stored
                // negative binding takes that same fallback, so the sentinel cannot
                // change an outcome, while a stored 0 stays a real assignment.
                ledgerPoint = program.uniformBlockBindingPoints.get(uniformIndex);
                uniformIndex++;
            }
            int point = guestBindingPoint(block, ledgerPoint);
            long sinkBuffer = 0L;
            long offset = 0L;
            long size = -1L;
            int guestBuffer = store.getIndexedBufferBinding(target, point);
            if (guestBuffer != 0 && store.ensureBufferInSink(guestBuffer)) {
                DirectGlRecords.Buffer rec = store.buffers.get(guestBuffer);
                if (rec != null && rec.sinkCreated) {
                    sinkBuffer = rec.sinkId;
                    // The scratch form: the two elements are read synchronously just below and
                    // nothing between here and those reads can re-enter this resolution.
                    long[] range = store.indexedBufferRangeScratch(target, point);
                    if (range != null) {
                        offset = range[0];
                        size = range[1];
                    }
                }
            }
            out[i] = new BlockBufferDesc(i, sinkBuffer, offset, size);
        }
        return out;
    }

    private DirectGlBlockBuffers() {
    }
}
