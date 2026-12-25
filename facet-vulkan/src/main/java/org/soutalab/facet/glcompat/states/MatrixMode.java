package org.soutalab.facet.glcompat.states;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLStateManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ARBImaging;
import org.lwjgl.opengl.GL11;

import java.util.List;

public class MatrixMode implements ISettableState<MatrixMode> {
    private static final Logger LOGGER = LogManager.getLogger(MatrixMode.class);

    /**
     * Accepted matrix modes, parallel to {@link #MATRIX_QUERIES}. Frozen lists,
     * aligned by index: the pairing is the contract {@link #getMatrix} reads, so
     * neither table may be rewritten through a held reference.
     */
    private static final List<Integer> MODES = List.of(
        GL11.GL_MODELVIEW, GL11.GL_PROJECTION, GL11.GL_TEXTURE, GL11.GL_COLOR
    );

    /** Matrix query token for each entry of {@link #MODES}, same index. */
    private static final List<Integer> MATRIX_QUERIES = List.of(
        GL11.GL_MODELVIEW_MATRIX, GL11.GL_PROJECTION_MATRIX,
        GL11.GL_TEXTURE_MATRIX, ARBImaging.GL_COLOR_MATRIX
    );

    protected int mode = GL11.GL_MODELVIEW;

    private static int indexOfMode(int candidate) {
        for (int i = 0; i < MODES.size(); i++) {
            if (MODES.get(i) == candidate) return i;
        }
        return -1;
    }

    public void setMode(int mode) {
        if (indexOfMode(mode) < 0) {
            // Invalid mode, do nothing on the cache
            return;
        }
        // Bypass means the cached mode is left untouched, even on a change.
        if (!GLStateManager.shouldBypassCache() && this.mode != mode) {
            this.mode = mode;
        }
    }

    public int getMatrix() {
        final int index = indexOfMode(mode);
        if (index >= 0) return MATRIX_QUERIES.get(index);
        LOGGER.warn("Unknown matrix mode {}, falling back to GL_MODELVIEW_MATRIX", mode);
        return GL11.GL_MODELVIEW_MATRIX;
    }

    @Override
    public MatrixMode set(MatrixMode state) {
        this.mode = state.mode;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if(this == state) return true;
        if(!(state instanceof MatrixMode matrixMode)) return false;
        return mode == matrixMode.mode;
    }

    @Override
    public MatrixMode copy() {
        return new MatrixMode().set(this);
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public static Logger getLOGGER() { return LOGGER; }
    public int getMode() { return mode; }
}
