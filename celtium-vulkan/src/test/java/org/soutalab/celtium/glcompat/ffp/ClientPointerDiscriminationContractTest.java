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
 * The per-attribute discrimination contract behind pre02 rows X3/X6 (0.1.4-rc.1/2,
 * split-array repack): a pointer describes client memory only when no buffer is
 * bound. The rc.2 disaster armed the repack on a VBO pointer read as a client
 * address and SIGSEGV'd; the descendant seat is {@link VAOManager}'s single store,
 * where the bound form keeps the value as a buffer offset and only the unbound form
 * becomes a client pointer or a client address.
 * <p>
 * {@link VAOManagerClientAddressTest} already pins the long form both ways (unbound
 * becomes the address, bound stays an offset) and the address-form upload extent.
 * This class pins the shapes that were still open: the ByteBuffer form under a bound
 * buffer (it must not be captured as client memory either), a split mix on one VAO
 * (client and buffer-backed attributes side by side discriminate per attribute, not
 * per draw), and the ByteBuffer form's upload extent capping at the captured
 * buffer's remaining bytes.
 */
class ClientPointerDiscriminationContractTest {

    private static VAOManager manager() {
        VAOManager manager = new VAOManager(4096);
        manager.init(1);
        return manager;
    }

    @Test
    void bufferBoundByteBufferPointerIsNotCapturedAsClientMemory() {
        VAOManager manager = manager();
        ByteBuffer pointer = ByteBuffer.allocateDirect(36).order(ByteOrder.nativeOrder());

        manager.setAttribute(0, 3, GL11.GL_FLOAT, false, 0, pointer, 7);
        VAOManager.Attrib attrib = manager.attrib(0);
        assertNull(attrib.clientPointer,
                "with a buffer bound, a ByteBuffer argument is not captured as client memory");
        assertEquals(0, attrib.clientAddress,
                "and does not become a client address either");
        assertEquals(7, attrib.vboId, "the attribute stays bound to its buffer");

        manager.enableAttribute(0);
        assertFalse(attrib.isClientSide(),
                "an enabled buffer-backed attribute is not client-side");
    }

    @Test
    void splitPointersDiscriminatePerAttribute() {
        VAOManager manager = manager();
        ByteBuffer vertices = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder());
        long address = MemoryUtilities.memAddress(vertices);

        // The client half of the split: a buffer-less long pointer (position).
        manager.setConventional(VAOManager.CONV_POSITION, 3, GL11.GL_FLOAT, false, 0, address, 0);
        // The buffer-backed half: a small offset into a bound buffer - the value the
        // rc.2 form misread as an address.
        manager.setAttribute(1, 2, GL11.GL_FLOAT, false, 8, 16L, 9);

        VAOManager.Attrib position = manager.conventional(VAOManager.CONV_POSITION);
        assertEquals(address, position.clientAddress, "the unbound pointer is the client address");
        VAOManager.Attrib other = manager.attrib(1);
        assertEquals(0, other.clientAddress,
                "the bound pointer stays an offset, never a client address");
        assertNull(other.clientPointer);
        assertEquals(9, other.vboId);
        assertEquals(16L, other.offset, "the offset itself is kept, as an offset");

        manager.setConventionalEnabled(VAOManager.CONV_POSITION, true);
        assertTrue(manager.hasAnyClientSideEnabledAttrib(),
                "the mix still counts as having client arrays: the client half uploads");
        assertTrue(position.isClientSide());
        assertFalse(other.isClientSide(),
                "while the buffer-backed half stays out of the client upload");
    }

    @Test
    void bufferFormUploadLengthCapsAtTheCapturedExtent() {
        VAOManager.Attrib attrib = new VAOManager.Attrib();
        attrib.size = 3;
        attrib.type = GL11.GL_FLOAT;
        attrib.stride = 32;
        ByteBuffer captured = ByteBuffer.allocateDirect(256).order(ByteOrder.nativeOrder());
        captured.limit(64);
        attrib.clientPointer = captured;

        assertEquals(64, VAOManager.computeUploadLength(attrib, 0, 4),
                "the strided extent (3 * 32 + 12 = 108) caps at the captured remaining (64)");
        captured.limit(256);
        assertEquals(108, VAOManager.computeUploadLength(attrib, 0, 4),
                "with room to spare the extent is the draw range's own");
        attrib.stride = -1;
        assertEquals(256, VAOManager.computeUploadLength(attrib, 0, 4),
                "a negative stride falls back to the captured remaining");
        assertEquals(0, VAOManager.computeUploadLength(attrib, 0, 0),
                "an empty draw uploads nothing");
    }
}
