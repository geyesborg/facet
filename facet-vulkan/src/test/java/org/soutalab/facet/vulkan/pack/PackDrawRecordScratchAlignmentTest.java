package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackDrawData;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * The draw-record scratch alignment contract (2026-12-10 pack frame-1
 * failure): {@code PackLane2Windows.patchUniforms} patches the 352-byte
 * {@link PackDrawData} record through aligned {@code JAVA_INT} /
 * {@code JAVA_FLOAT} accesses on the CPU scratch segment. The FFM rejects
 * an aligned access on an alignment-1 heap segment whatever the offset, so
 * a {@code byte[]}-backed scratch kills every pack draw on frame 1 with
 * {@code IllegalArgumentException: Target offset 320 is incompatible with
 * alignment constraint 4 (of i4) for segment ... byteSize: 352} - the
 * failure that disabled both BSL and Complementary in the 2026-12-10
 * census legs. The {@code int[]} backing (2efbe0396) is the fix; this test
 * pins the behaviour, not the source shape, so a backing regression fails
 * here instead of in a leg.
 */
class PackDrawRecordScratchAlignmentTest {

    /** Every PackDrawData field offset accepts the aligned access its type implies. */
    @Test
    void scratchAcceptsAlignedAccessAtEveryDrawFieldOffset() {
        MemorySegment scratch = PackLane2Windows.newDrawRecordScratch();
        assertEquals(PackDrawData.STRIDE_BYTES, scratch.byteSize());
        float[] matrix = new float[16];
        for (int i = 0; i < matrix.length; i++) {
            matrix[i] = i + 0.5f;
        }
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            long offset = field.offsetBytes();
            switch (field.glslType()) {
                case "int" -> {
                    assertDoesNotThrow(() -> scratch.set(ValueLayout.JAVA_INT, offset, 7),
                            "aligned int access rejected at " + field.planName()
                                    + " offset " + offset);
                    assertEquals(7, scratch.get(ValueLayout.JAVA_INT, offset));
                }
                case "vec4" -> {
                    assertDoesNotThrow(() -> scratch.set(ValueLayout.JAVA_FLOAT, offset, 1.5f),
                            "aligned float access rejected at " + field.planName()
                                    + " offset " + offset);
                    assertEquals(1.5f, scratch.get(ValueLayout.JAVA_FLOAT, offset));
                }
                case "mat4" -> assertDoesNotThrow(
                        () -> MemorySegment.copy(matrix, 0, scratch,
                                ValueLayout.JAVA_FLOAT, offset, 16),
                        "aligned mat4 copy rejected at " + field.planName()
                                + " offset " + offset);
                case "mat3" -> {
                    // std430 mat3: three vec3 columns at a 16-byte column stride.
                    for (int column = 0; column < 3; column++) {
                        long columnOffset = offset + column * 16L;
                        assertDoesNotThrow(
                                () -> MemorySegment.copy(matrix, 0, scratch,
                                        ValueLayout.JAVA_FLOAT, columnOffset, 3),
                                "aligned mat3 column copy rejected at " + field.planName()
                                        + " offset " + columnOffset);
                    }
                }
                default -> throw new AssertionError("unhandled field type " + field.glslType());
            }
        }
    }

    /** The exact failing access of the 2026-12-10 legs, on the instance's own scratch. */
    @Test
    void windowInstanceScratchAcceptsTheRenderStageWrite() throws Exception {
        PackLane2Windows windows = new PackLane2Windows(new Lane2CaptureSession(1L));
        Field scratchField = PackLane2Windows.class.getDeclaredField("drawRecordScratch");
        scratchField.setAccessible(true);
        MemorySegment scratch = (MemorySegment) scratchField.get(windows);
        int renderStageOffset = PackDrawData.offsetOf("renderStage");
        assertEquals(320, renderStageOffset);
        assertDoesNotThrow(() -> scratch.set(ValueLayout.JAVA_INT, renderStageOffset, 19),
                "the renderStage write at offset 320 was rejected on the window's"
                        + " draw-record scratch: its backing lost 4-byte alignment");
        assertEquals(19, scratch.get(ValueLayout.JAVA_INT, renderStageOffset));
    }
}
