package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


/**
 * The packed-vertex view the streaming drawer and the batched TESR path read.
 *
 * <p>Vertices live in {@link #getRawBuffer()} as consecutive groups of eight
 * ints ({@link org.soutalab.facet.glcompat.gtnh.client.renderer.cel.util.ModelQuadUtil#VERTEX_SIZE}),
 * vertex {@code n} starting at int {@code n * 8}. Slot order is fixed whether
 * or not the current format fills a slot; the {@code has*} queries report
 * which optional slots are live and which a writer must fill from GL state:
 * 0-2 position XYZ and 3-4 texture UV as raw float bits, 5 colour as
 * {@code 0xAABBGGRR}, 6 normal as three signed bytes {@code x | y << 8 | z << 16}
 * (each -127..127), 7 lightmap as {@code blockLight | skyLight << 16}
 * (each 0..65535). Implementors, including the host {@code BufferBuilder}
 * adapter, must expose exactly this order and these units.
 */
public interface ITessellatorData {

    boolean isDrawing();
    void setDrawing(boolean drawing);
    int getVertexCount();

    /** @return the packed vertices in the eight-int layout described above */
    int[] getRawBuffer();

    /** @return the next free int index in {@link #getRawBuffer()}, not a byte offset */
    int getRawBufferIndex();
    int getRawBufferSize();
    void setRawBufferSize(int size);
    void setRawBuffer(int[] buffer);
    int getDrawMode();
    boolean hasTexture();
    boolean hasColor();
    boolean hasNormals();
    boolean hasBrightness();
    void angelica$reset();
}
