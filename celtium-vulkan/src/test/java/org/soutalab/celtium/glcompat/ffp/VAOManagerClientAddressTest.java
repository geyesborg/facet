package org.soutalab.celtium.glcompat.ffp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.celtium.glcompat.gtnh.bytebuf.MemoryUtilities;

/**
 * The client-address contract of {@link VAOManager}: a pointer set in the long form with
 * no buffer bound is a client-memory address (the LWJGL memAddress spelling of a client
 * array), and the manager must treat the attribute as client-side so the draw-time upload
 * can carry it into the client-arrays VBO. Before this, such an attribute was recorded as
 * buffer 0 at a raw-address offset, the upload skipped it, and the draw fell at the draw
 * assembler's attrib-buffer-unready gate - or, mixed beside uploaded attributes, fed the
 * repack overflow (measured: glprobe (b) seats B and repack, one drop of each per frame).
 */
class VAOManagerClientAddressTest {

    private static VAOManager manager() {
        VAOManager manager = new VAOManager(4096);
        manager.init(1);
        return manager;
    }

    @Test
    void bufferLessLongPointerIsRecordedAsAClientAddress() {
        VAOManager manager = manager();
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 3 * 4).order(ByteOrder.nativeOrder());
        long address = MemoryUtilities.memAddress(vertices);

        manager.setConventional(VAOManager.CONV_POSITION, 3, GL11.GL_FLOAT, false, 0, address, 0);
        VAOManager.Attrib attrib = manager.conventional(VAOManager.CONV_POSITION);
        assertEquals(address, attrib.clientAddress,
                "a buffer-less long pointer is the client address itself");
        assertNull(attrib.clientPointer, "the address form carries no buffer object");

        manager.setConventionalEnabled(VAOManager.CONV_POSITION, true);
        assertTrue(attrib.isClientSide(), "an enabled address attribute is client-side");
        assertTrue(manager.hasAnyClientSideEnabledAttrib(),
                "the draw-time client-array upload must see the attribute");
    }

    @Test
    void bufferBoundLongPointerStaysABufferOffset() {
        VAOManager manager = manager();
        manager.setAttribute(0, 3, GL11.GL_FLOAT, false, 24, 128L, 5);
        VAOManager.Attrib attrib = manager.attrib(0);
        assertEquals(0, attrib.clientAddress,
                "with a buffer bound the long argument is an offset into that buffer");
        assertFalse(attrib.isClientSide());
    }

    @Test
    void addressUploadLengthIsTheDrawRangeExtent() {
        VAOManager.Attrib attrib = new VAOManager.Attrib();
        attrib.size = 3;
        attrib.type = GL11.GL_FLOAT;
        attrib.stride = 0;
        assertEquals(48, VAOManager.computeAddressUploadLength(attrib, 0, 4),
                "tightly packed: (first + count - 1) * byteSize + byteSize");
        attrib.stride = 24;
        assertEquals(84, VAOManager.computeAddressUploadLength(attrib, 0, 4),
                "strided: the last vertex contributes only its own components");
        assertEquals(108, VAOManager.computeAddressUploadLength(attrib, 1, 4),
                "the extent is measured from the pointer base, first included");
        assertEquals(0, VAOManager.computeAddressUploadLength(attrib, 0, 0),
                "an empty draw touches nothing");
        attrib.stride = -1;
        assertEquals(0, VAOManager.computeAddressUploadLength(attrib, 0, 4),
                "a negative stride has no usable bound");
    }
}
