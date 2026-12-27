package org.soutalab.facet.glcompat.recording;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormat;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Represents an accumulated draw call during display list compilation.
 * Matrix-as-Data Architecture: Stores untransformed vertices + captured matrix.
 * The matrix will be applied at runtime, not baked into vertices.
 */
public final class AccumulatedDraw {
    public final VertexFormat format;
    public final List<ByteBuffer> drawBuffers;
    /**
     * The draw mode of each entry in {@link #drawBuffers}, in the same order. A
     * merged draw can span a mode change (a list that draws quads, then
     * triangles, in one format with no state command between), and the VBO
     * builder replays each maximal same-mode run under its own mode; carrying
     * only the first draw's mode replayed every later buffer under it, so
     * triangles were quad-converted and quads drawn as raw triangles.
     */
    public final List<Integer> drawModes;
    /** The first buffer's draw mode, {@code drawModes.get(0)}. */
    public final int drawMode;
    public final int commandIndex; // Next raw-command slot at record time; the draw replays before that slot
    public final int stateGeneration; // State generation at record time; a change closes the draw merge
    public RestoreData restoreData;

    public AccumulatedDraw(DirectTessellator tessellator, int commandIndex, int stateGeneration, boolean copyLast) {
        this.format = tessellator.getVertexFormat();
        this.drawMode = tessellator.getDrawMode();
        this.drawBuffers = new ArrayList<>();
        this.drawBuffers.add(tessellator.allocateBufferCopy());
        this.drawModes = new ArrayList<>();
        this.drawModes.add(this.drawMode);
        this.commandIndex = commandIndex;
        this.stateGeneration = stateGeneration;

        if (copyLast) {
            this.restoreData = new RestoreData(tessellator);
        }
    }


    public void mergeDraw(DirectTessellator tessellator, boolean copyLast) {
        // One accumulated draw replays under one vertex format: the builder
        // groups by format flags and counts vertices at that format's stride,
        // so a buffer packed in another format would be counted and read at
        // the wrong stride. The merge seat in DisplayListManager already
        // splits on format identity; refuse a different layout here too,
        // before allocating the copy. A different draw mode is legal and is
        // recorded per buffer above.
        if (tessellator.getVertexFormat().getVertexFlags() != this.format.getVertexFlags()) {
            throw new IllegalArgumentException(
                    "cannot merge a draw of format flags "
                            + tessellator.getVertexFormat().getVertexFlags()
                            + " into an accumulated draw of format flags "
                            + this.format.getVertexFlags());
        }
        this.drawBuffers.add(tessellator.allocateBufferCopy());
        this.drawModes.add(tessellator.getDrawMode());

        if (copyLast) {
            this.restoreData = new RestoreData(tessellator);
        }
    }

    /**
     * The number of maximal same-mode runs in {@link #drawModes}: the number
     * of VBO draws {@code DisplayListVBOBuilder} compiles this accumulated
     * draw into, and therefore the number of draw ranges
     * {@code CommandBufferBuilder} must emit for it. Both read this one
     * count so their VBO indices cannot drift apart on a mode change.
     */
    public int modeRunCount() {
        int runs = 0;
        int previous = 0;
        for (int i = 0; i < drawModes.size(); i++) {
            int mode = drawModes.get(i);
            if (i == 0 || mode != previous) {
                runs++;
            }
            previous = mode;
        }
        return runs;
    }

    /**
     * Holds last vertex attribute values for GL state restoration after VBO draw.
     * Used to sync GLSM cache with actual GL state after VBO rendering.
     */
    public static final class RestoreData {
        public final int lastColor;
        public final int lastNormal;
        public final float lastTexCoordU;
        public final float lastTexCoordV;
        public final int flags;

        public RestoreData(DirectTessellator tessellator) {
            this.lastColor = tessellator.getPackedColor();
            this.lastNormal = tessellator.getPackedNormal();
            this.lastTexCoordU = (float) tessellator.getLastTextureU();
            this.lastTexCoordV = (float) tessellator.getLastTextureV();
            this.flags = tessellator.getVertexFormat().getVertexFlags();
        }
    }
}
