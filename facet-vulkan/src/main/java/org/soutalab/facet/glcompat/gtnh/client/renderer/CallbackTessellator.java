package org.soutalab.facet.glcompat.gtnh.client.renderer;

/*
 * Minimal GTNHLib subset, included file-by-file for facet's glcompat layer (S4).
 * Source: GTNHLib (LGPL-3.0), path client/renderer/CallbackTessellator.java.
 * License: LGPL-3.0. See THIRD_PARTY_NOTICES.md. Only files with a proven consumer
 * in the converted GLSM are present; nothing else of GTNHLib is imported.
 */


import java.nio.ByteBuffer;

/**
 * A {@link DirectTessellator} that reports each draw to a callback; when the
 * callback answers true the tessellator resets itself for the next batch.
 */
public final class CallbackTessellator extends DirectTessellator {

    private DirectDrawCallback drawCallback;

    public CallbackTessellator(DirectDrawCallback callback) {
        super(TessellatorManager.DEFAULT_BUFFER_SIZE);
        this.drawCallback = callback;
    }

    public CallbackTessellator(ByteBuffer initial, DirectDrawCallback callback) {
        super(initial);
        this.drawCallback = callback;
    }

    public CallbackTessellator(ByteBuffer initial) {
        super(initial);
    }

    public CallbackTessellator(int capacity) {
        super(capacity);
    }

    public CallbackTessellator(int capacity, boolean deleteAfter) {
        super(capacity, deleteAfter);
    }

    public CallbackTessellator(ByteBuffer initial, boolean deleteAfter) {
        super(initial, deleteAfter);
    }

    @Override
    public int draw() {
        final int result = super.draw();
        if (drawCallback != null && drawCallback.onDraw(this)) {
            reset();
        }
        return result;
    }

    public void setDrawCallback(DirectDrawCallback drawCallback) {
        this.drawCallback = drawCallback;
    }
}
