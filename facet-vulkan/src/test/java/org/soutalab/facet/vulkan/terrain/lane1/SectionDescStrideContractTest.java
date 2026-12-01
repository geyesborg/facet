package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

/**
 * The guard the 2026-11-30 terrain fragmentation regression slipped past CI without:
 * the Java descriptor stride and the compiled GLSL stride are two statements of one
 * contract, and only a real compile can compare them. R-96 path A grew the record to
 * 13 ints (52 B of fields); Java packed the records at 56 B, but std430 rounds the
 * struct's array stride up to 64 (the {@code ivec3} member's alignment is 16), so the
 * GPU read every descriptor past slot 0 shifted by a growing +8 B per index and most
 * terrain silently vanished while every Java-side counter reported completion.
 * {@code GeometryLayoutContractTest} pins the Java layout against itself; this test
 * compiles the three Lane 1 programs that read the descriptor buffer with the
 * production shaderc route and pins the SPIR-V {@code ArrayStride} of the
 * {@code SectionDesc} runtime array - and its member offsets - to the Java contract.
 * This is compiler-output evidence only, not GPU or image evidence.
 */
class SectionDescStrideContractTest {

    /**
     * Member offsets of the GLSL {@code SectionDesc} in declaration order. They mirror
     * the Java {@code writeTo} field offsets: the {@code ivec3} head is one member at 0
     * (covering sectionX/Y/Z at 0/4/8), then flags at 12, the two slab offsets at 16
     * and 24, and the six trailing ints at 32..52 (the midBlockBase of the at_midBlock
     * supply occupies four of the record's former padding bytes, so the stride is
     * unchanged).
     */
    private static final int[] EXPECTED_MEMBER_OFFSETS = {0, 12, 16, 24, 32, 36, 40, 44, 48, 52};

    private static final int OP_TYPE_RUNTIME_ARRAY = 29;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;
    private static final int DECORATION_ARRAY_STRIDE = 6;
    private static final int DECORATION_OFFSET = 35;

    @Test
    void cullComputeDescriptorStrideMatchesTheJavaRecord() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        assertDescriptorStride(
                ModShaderCompiler.compileCompute(Lane1Shaders.CULL_COMPUTE), "CULL_COMPUTE");
    }

    @Test
    void axisVertexDescriptorStrideMatchesTheJavaRecord() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        assertDescriptorStride(
                ModShaderCompiler.compile(Lane1Shaders.AXIS_VERTEX, true), "AXIS_VERTEX");
    }

    @Test
    void generalVertexDescriptorStrideMatchesTheJavaRecord() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        assertDescriptorStride(
                ModShaderCompiler.compile(Lane1Shaders.GENERAL_VERTEX, true), "GENERAL_VERTEX");
    }

    private static void assertDescriptorStride(byte[] spirv, String program) {
        ByteBuffer code = ByteBuffer.wrap(spirv).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0x07230203, code.getInt(0), program + " carries the SPIR-V magic word");
        Map<Integer, Integer> runtimeArrayElement = new HashMap<>();
        Map<Integer, Integer> structMemberCounts = new HashMap<>();
        Map<Integer, Integer> arrayStrides = new HashMap<>();
        Map<Integer, Map<Integer, Integer>> memberOffsets = new HashMap<>();
        for (int at = 20; at < code.limit();) {
            int header = code.getInt(at);
            int words = header >>> 16;
            int op = header & 0xFFFF;
            assertTrue(words > 0 && at + words * 4 <= code.limit(),
                    program + " is a well-formed instruction stream");
            if (op == OP_TYPE_RUNTIME_ARRAY) {
                runtimeArrayElement.put(code.getInt(at + 4), code.getInt(at + 8));
            } else if (op == OP_TYPE_STRUCT) {
                structMemberCounts.put(code.getInt(at + 4), words - 2);
            } else if (op == OP_DECORATE && words >= 4
                    && code.getInt(at + 8) == DECORATION_ARRAY_STRIDE) {
                arrayStrides.put(code.getInt(at + 4), code.getInt(at + 12));
            } else if (op == OP_MEMBER_DECORATE && words >= 5
                    && code.getInt(at + 12) == DECORATION_OFFSET) {
                memberOffsets.computeIfAbsent(code.getInt(at + 4), k -> new TreeMap<>())
                        .put(code.getInt(at + 8), code.getInt(at + 16));
            }
            at += words * 4;
        }
        // The descriptor struct is the runtime-array element whose member offsets are
        // the contract's; no other Lane 1 struct shares that shape.
        int descriptorArrays = 0;
        Integer descriptorStride = null;
        for (Map.Entry<Integer, Integer> array : runtimeArrayElement.entrySet()) {
            int element = array.getValue();
            Map<Integer, Integer> offsets = memberOffsets.get(element);
            if (offsets == null || offsets.size() != EXPECTED_MEMBER_OFFSETS.length) {
                continue;
            }
            boolean shapeMatches = true;
            for (int member = 0; member < EXPECTED_MEMBER_OFFSETS.length; member++) {
                if (!Integer.valueOf(EXPECTED_MEMBER_OFFSETS[member]).equals(offsets.get(member))) {
                    shapeMatches = false;
                    break;
                }
            }
            if (!shapeMatches) {
                continue;
            }
            descriptorArrays++;
            assertEquals(Integer.valueOf(EXPECTED_MEMBER_OFFSETS.length),
                    structMemberCounts.get(element),
                    program + ": the descriptor struct has the contract's member count");
            descriptorStride = arrayStrides.get(array.getKey());
        }
        assertEquals(1, descriptorArrays,
                program + ": exactly one SectionDesc-shaped runtime array is present");
        assertNotNull(descriptorStride, program + ": the descriptor array carries an ArrayStride");
        assertEquals(SectionDesc.BYTE_SIZE, descriptorStride.longValue(),
                program + ": the compiled std430 stride must equal the Java record size, "
                        + "or the GPU reads every descriptor past slot 0 shifted");
    }
}
