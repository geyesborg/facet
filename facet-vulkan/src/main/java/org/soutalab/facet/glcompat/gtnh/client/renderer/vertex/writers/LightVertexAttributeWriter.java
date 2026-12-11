package org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.writers;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.*;
import static org.soutalab.facet.glcompat.gtnh.client.renderer.cel.util.ModelQuadUtil.*;

import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;

public final class LightVertexAttributeWriter implements IVertexAttributeWriter {

    /** One packed 4-byte word, stored verbatim. */
    private static final int BYTE_SIZE = 4;

    private static int writePacked(long pointer, int packed) {
        memPutInt(pointer, packed);
        return BYTE_SIZE;
    }

    @Override
    public int writeAttribute(long pointer, int[] data, int index) {
        return writePacked(pointer, data[index | LIGHT_INDEX]);
    }

    @Override
    public int writeAttribute(long pointer, DirectTessellator tessellator) {
        return writePacked(pointer, tessellator.getPackedBrightness());
    }

    @Override
    public int readAttribute(long pointer, DirectTessellator tessellator) {
        tessellator.setPackedBrightnessRaw(memGetInt(pointer));
        return BYTE_SIZE;
    }
}
