package org.soutalab.facet.glcompat.recording.commands;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMVertexInput;
import org.soutalab.facet.glcompat.GLStateManager;
import org.lwjgl.opengl.GL15;

import java.util.Objects;

/**
 * Shared GPU triple (VAO + VBO + EBO) backing every baked indexed draw of one
 * attrib-layout group in a compiled display list. Owned by the list; freed on delete.
 *
 * <p>The VAO is created on first {@link #bind()} in whichever context replays the list
 * rather than at compile time: a list compiled during the splash screen belongs to that
 * context, and a vertex array name from another context is not usable here.
 */
public final class IndexedDrawBatch {
    private final AttribLayoutKey layout;
    private int sharedVBO;
    private int sharedEBO;
    private int vao;
    private GLContextState vaoCtx;
    private boolean deleted;

    public IndexedDrawBatch(AttribLayoutKey layout, int sharedVBO, int sharedEBO) {
        // bind() dereferences the layout only after generating and binding a
        // VAO and binding the VBO, so a null layout died mid-bind with the
        // fresh VAO left bound and unnamed; a zero or negative buffer name
        // is the reserved no-buffer name (or no name at all), so bind()
        // would point the attrib arrays at no buffer and delete() would
        // silently skip freeing it. Refuse both where the triple is frozen.
        // The sole production producer (IndexedDrawBatchBuilder) passes the
        // group's layout key and fresh glGenBuffers names, so no real batch
        // changes.
        this.layout = Objects.requireNonNull(layout, "layout");
        if (sharedVBO <= 0 || sharedEBO <= 0) {
            throw new IllegalArgumentException("shared buffer names must be positive: vbo="
                    + sharedVBO + " ebo=" + sharedEBO);
        }
        this.sharedVBO = sharedVBO;
        this.sharedEBO = sharedEBO;
    }

    public int getSharedVBO() { return sharedVBO; }
    public int getSharedEBO() { return sharedEBO; }

    public void bind() {
        final GLContextState glCtx = GLStateManager.ctx();
        if (vaoCtx == glCtx) {
            GLSMVertexInput.glBindVertexArray(vao);
            return;
        }
        final int prevVBO = GLStateManager.getBoundVBO();
        final int v = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(v);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, sharedVBO);
        final int stride = layout.stride();
        for (int i = 0; i < layout.locations.length; i++) {
            final int loc = layout.locations[i];
            GLSMVertexInput.glVertexAttribPointer(loc, layout.sizes[i], layout.types[i], layout.normalized[i], stride, layout.offset(i));
            GLSMVertexInput.glEnableVertexAttribArray(loc);
        }
        glCtx.vaos.setFormatVertexFlags(glCtx.vaos.currentClientArrayVertexFlags());
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedEBO);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVBO);
        vao = v;
        vaoCtx = glCtx;
    }

    public void delete() {
        if (deleted) return;
        deleted = true;
        if (vaoCtx == GLStateManager.ctx()) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (sharedVBO != 0) GLSMBuffers.glDeleteBuffers(sharedVBO);
        if (sharedEBO != 0) GLSMBuffers.glDeleteBuffers(sharedEBO);
        vao = sharedVBO = sharedEBO = 0;
        vaoCtx = null;
    }

    @Override
    public String toString() {
        return "IndexedDrawBatch(vao=" + vao + ", vbo=" + sharedVBO + ", ebo=" + sharedEBO + ")";
    }
}
