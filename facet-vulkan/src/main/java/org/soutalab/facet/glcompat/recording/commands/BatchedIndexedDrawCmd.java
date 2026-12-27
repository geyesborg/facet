package org.soutalab.facet.glcompat.recording.commands;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLSMDraws;
import org.soutalab.facet.glcompat.GLSMVertexInput;

import java.util.Objects;

/**
 * Placeholder command for one baked indexed draw. Recorded into the command stream as a
 * complex object at capture time and {@link #fill}ed once the {@link IndexedDrawBatch}
 * for its layout group has been built at the end of list compilation.
 */
public final class BatchedIndexedDrawCmd implements DisplayListCommand {
    private IndexedDrawBatch batch;
    private int drawMode;
    private int indexCount;
    private int indexType;
    private long indexByteOffset;

    public void fill(IndexedDrawBatch batch, int drawMode, int indexCount, int indexType, long indexByteOffset) {
        // The placeholder is filled exactly once, when its layout group's
        // batch is built. Nothing checked that: a second fill silently
        // replaced the recorded draw with another batch/count/offset (the
        // first batch's slice then replayed nothing, or the wrong slice),
        // a null batch froze a placeholder execute() silently skips, and a
        // non-positive count or negative offset went straight to
        // glDrawElements. Refuse the desync where the draw is frozen. The
        // sole production producer (IndexedDrawBatchBuilder's commit)
        // fills each placeholder once with a built batch, the capture's
        // positive index count and its non-negative EBO byte offset, so
        // no real draw changes.
        if (this.batch != null) {
            throw new IllegalStateException("batched indexed draw placeholder already filled");
        }
        Objects.requireNonNull(batch, "batch");
        if (indexCount <= 0) {
            throw new IllegalArgumentException("indexCount must be positive: " + indexCount);
        }
        if (indexByteOffset < 0) {
            throw new IllegalArgumentException("indexByteOffset must not be negative: " + indexByteOffset);
        }
        this.batch = batch;
        this.drawMode = drawMode;
        this.indexCount = indexCount;
        this.indexType = indexType;
        this.indexByteOffset = indexByteOffset;
    }

    public int getDrawMode() { return drawMode; }
    public int getIndexCount() { return indexCount; }
    public int getIndexType() { return indexType; }
    public long getIndexByteOffset() { return indexByteOffset; }

    @Override
    public void execute() {
        if (batch == null) return;
        final int callerVao = GLSMVertexInput.getBoundVAO();
        try {
            batch.bind();
            GLSMDraws.glDrawElements(drawMode, indexCount, indexType, indexByteOffset);
        } finally {
            GLSMVertexInput.glBindVertexArray(callerVao);
        }
    }

    @Override
    public String toString() {
        return "BatchedIndexedDrawCmd(batch=" + batch + ", mode=" + drawMode + ", count=" + indexCount + ", type=" + indexType + ", offset=" + indexByteOffset + ")";
    }
}
