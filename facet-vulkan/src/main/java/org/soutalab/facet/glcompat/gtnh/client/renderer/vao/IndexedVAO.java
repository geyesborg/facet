package org.soutalab.facet.glcompat.gtnh.client.renderer.vao;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import org.lwjgl.opengl.GL11;

import org.soutalab.facet.glcompat.gtnh.client.renderer.vbo.IVertexBuffer;

public class IndexedVAO extends BaseVAO {

    private final IndexBuffer ebo;

    public IndexedVAO(IVertexBuffer vbo, IndexBuffer ebo) {
        super(vbo);
        this.ebo = ebo;
    }

    @Override
    protected void setupVAOStates() {
        super.setupVAOStates();
        ebo.bind();
    }

    @Override
    public void delete() {
        super.delete();
        ebo.delete();
    }

    @Override
    public void draw() {
        GL11.glDrawElements(vbo.getDrawMode(), vbo.getVertexCount(), ebo.indexType(), 0);
    }

    @Override
    public void draw(int first, int count) {
        GL11.glDrawElements(vbo.getDrawMode(), count, ebo.indexType(), (long) first * ebo.indexSize());
    }

    @Override
    public void draw(int drawMode, int first, int count) {
        GL11.glDrawElements(drawMode, count, ebo.indexType(), (long) first * ebo.indexSize());
    }

    public final IndexBuffer getEBO() {
        return this.ebo;
    }
}
