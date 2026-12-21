package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Behavioral round-trip for the rasterizer state commands recorded by
 * q-facet-v040-2436 (glPolygonOffsetClamp, glSampleCoverage, glPatchParameter*,
 * glMinSampleShading, glPrimitiveBoundingBox, glProvokingVertex, glClampColor).
 * Records through {@link CommandRecorder}, copies through
 * {@link CommandBufferProcessor} (the finalize pass every compiled list goes
 * through), then walks the result with {@link GLCommand#getCommandSize} and
 * reads the operands back: the serialized form must be self-consistent and
 * lossless, or playback would misparse the stream.
 */
class RasterizerStateRecordingRoundTripTest {

    @Test
    void rasterizerStateCommandsSurviveRecordCopyAndReadBack() {
        CommandRecorder recorder = new CommandRecorder();
        recorder.recordPolygonOffsetClamp(1.5f, -2.0f, 0.25f);
        recorder.recordSampleCoverage(0.5f, true);
        recorder.recordPatchParameteri(0x8E72, 7);
        recorder.recordPatchParameterfv(0x8E74, FloatBuffer.wrap(new float[]{0.1f, 0.2f, 0.3f, 0.4f}));
        recorder.recordMinSampleShading(0.75f);
        recorder.recordPrimitiveBoundingBox(-0.5f, -0.25f, 0.0f, 0.5f, 1.5f, 1.25f, 2.0f, 2.5f);
        recorder.recordProvokingVertex(0x8E4D);
        recorder.recordClampColor(0x891C, 1);
        assertEquals(8, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }

        int[] expected = {
            GLCommand.POLYGON_OFFSET_CLAMP, GLCommand.SAMPLE_COVERAGE, GLCommand.PATCH_PARAMETERI,
            GLCommand.PATCH_PARAMETERFV, GLCommand.MIN_SAMPLE_SHADING, GLCommand.PRIMITIVE_BOUNDING_BOX,
            GLCommand.PROVOKING_VERTEX, GLCommand.CLAMP_COLOR
        };
        long ptr = out.address();
        long end = ptr + out.size();
        int i = 0;
        while (ptr < end) {
            int cmd = memGetInt(ptr);
            assertEquals(expected[i++], cmd, "opcode at stream index " + (i - 1));
            ptr += GLCommand.getCommandSize(cmd, ptr);
        }
        assertEquals(expected.length, i);
        assertEquals(end, ptr, "size walk must end exactly at the buffer end");

        out.resetRead();
        assertEquals(GLCommand.POLYGON_OFFSET_CLAMP, out.readInt());
        assertEquals(1.5f, out.readFloat());
        assertEquals(-2.0f, out.readFloat());
        assertEquals(0.25f, out.readFloat());
        assertEquals(GLCommand.SAMPLE_COVERAGE, out.readInt());
        assertEquals(0.5f, out.readFloat());
        assertEquals(1, out.readInt());
        assertEquals(GLCommand.PATCH_PARAMETERI, out.readInt());
        assertEquals(0x8E72, out.readInt());
        assertEquals(7, out.readInt());
        assertEquals(GLCommand.PATCH_PARAMETERFV, out.readInt());
        assertEquals(0x8E74, out.readInt());
        assertEquals(4, out.readInt());
        assertEquals(0.1f, out.readFloat());
        assertEquals(0.2f, out.readFloat());
        assertEquals(0.3f, out.readFloat());
        assertEquals(0.4f, out.readFloat());
        assertEquals(GLCommand.MIN_SAMPLE_SHADING, out.readInt());
        assertEquals(0.75f, out.readFloat());
        assertEquals(GLCommand.PRIMITIVE_BOUNDING_BOX, out.readInt());
        assertEquals(-0.5f, out.readFloat());
        assertEquals(-0.25f, out.readFloat());
        assertEquals(0.0f, out.readFloat());
        assertEquals(0.5f, out.readFloat());
        assertEquals(1.5f, out.readFloat());
        assertEquals(1.25f, out.readFloat());
        assertEquals(2.0f, out.readFloat());
        assertEquals(2.5f, out.readFloat());
        assertEquals(GLCommand.PROVOKING_VERTEX, out.readInt());
        assertEquals(0x8E4D, out.readInt());
        assertEquals(GLCommand.CLAMP_COLOR, out.readInt());
        assertEquals(0x891C, out.readInt());
        assertEquals(1, out.readInt());
        assertFalse(out.hasRemaining());

        recorder.free();
        out.free();
    }
}
