package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.states.PixelStoreState;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A recorded texture command replays its pixels under the unpack snapshot
 * taken at record time: execute() forces that state before the upload and
 * restores it after. A command frozen with pixels but no snapshot therefore
 * only died unnamed inside PixelStoreState.applyDiff at replay, while the
 * no-pixels half was already normalized to a null snapshot. Each command
 * now refuses pixels without a snapshot by name where it freezes; the
 * recorder always passes the live unpack state, and a null-pixels command
 * still needs (and keeps) no snapshot.
 */
class TexImageCmdUnpackSnapshotContractTest {

    private static ByteBuffer pixels() {
        return ByteBuffer.allocate(4);
    }

    @Test
    void pixelsWithoutUnpackSnapshotRefusedByName() {
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexImage1DCmd(0, 0, 0, 1, 0, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexImage2DCmd(0, 0, 0, 1, 1, 0, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexImage3DCmd(0, 0, 0, 1, 1, 1, 0, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexSubImage1DCmd(0, 0, 0, 1, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexSubImage2DCmd(0, 0, 0, 0, 1, 1, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> new TexSubImage3DCmd(0, 0, 0, 0, 0, 1, 1, 1, 0, 0, pixels(), null)).getMessage());
    }

    @Test
    void factoryPixelsWithoutUnpackSnapshotRefusedByName() {
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> TexImage2DCmd.fromByteBuffer(0, 0, 0, 1, 1, 0, 0, 0, pixels(), null)).getMessage());
        assertEquals("unpack", assertThrows(NullPointerException.class,
                () -> TexSubImage2DCmd.fromByteBuffer(0, 0, 0, 0, 1, 1, 0, 0, pixels(), null)).getMessage());
    }

    @Test
    void pixelsWithUnpackSnapshotStillFreeze() {
        PixelStoreState unpack = PixelStoreState.DEFAULT;
        assertSame(unpack, new TexImage2DCmd(0, 0, 0, 1, 1, 0, 0, 0, pixels(), unpack).unpack());
        assertSame(unpack, new TexSubImage3DCmd(0, 0, 0, 0, 0, 1, 1, 1, 0, 0, pixels(), unpack).unpack());
    }

    @Test
    void noPixelsStillNeedsNoSnapshot() {
        assertNull(new TexImage2DCmd(0, 0, 0, 1, 1, 0, 0, 0, null, null).unpack());
        // A snapshot handed over with no pixels is still normalized away.
        assertNull(new TexImage2DCmd(0, 0, 0, 1, 1, 0, 0, 0, null, PixelStoreState.DEFAULT).unpack());
        assertNull(TexSubImage2DCmd.fromByteBuffer(0, 0, 0, 0, 1, 1, 0, 0, null, null).unpack());
    }
}
