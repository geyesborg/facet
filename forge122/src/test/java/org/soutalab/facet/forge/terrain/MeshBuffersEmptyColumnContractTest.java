package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * #1822 upload path: a build without an optional column (auxiliary ids, mid-texcoord,
 * mid-block) answers the column accessors with one shared empty array instead of a new one
 * per call - the zero-copy stager asks for all three on every staged section. A build that
 * carries a column still gets a fresh concatenated copy, because the staged descriptor
 * outlives the pooled buffers.
 */
class MeshBuffersEmptyColumnContractTest {

    @Test
    void aBuildWithoutColumnsReturnsTheSameEmptyArrays() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(false, false, false);
        short[] aux = buffers.auxColumn();
        float[] mid = buffers.midTexCoordColumn();
        int[] midBlock = buffers.midBlockColumn();

        MeshBuffers other = new MeshBuffers();
        other.reset(false, false, false);
        assertEquals(0, aux.length);
        assertEquals(0, mid.length);
        assertEquals(0, midBlock.length);
        assertSame(aux, other.auxColumn(), "aux column: one shared empty array");
        assertSame(mid, other.midTexCoordColumn(), "mid-texcoord column: one shared empty array");
        assertSame(midBlock, other.midBlockColumn(), "mid-block column: one shared empty array");
    }

    @Test
    void aBuildWithColumnsStillGetsFreshCopies() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(true, true, true);
        assertNotSame(buffers.auxColumn(), buffers.auxColumn(), "an enabled aux column is a fresh copy");
        assertNotSame(buffers.midTexCoordColumn(), buffers.midTexCoordColumn(),
                "an enabled mid-texcoord column is a fresh copy");
        assertNotSame(buffers.midBlockColumn(), buffers.midBlockColumn(),
                "an enabled mid-block column is a fresh copy");
    }
}
