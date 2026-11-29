package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R32G32B32A32_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R32G32B32_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R32G32_SINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R32_SINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R32_UINT;

/**
 * The reflection-to-vertex-format contract (Q9-4): the VkFormat assembled for a
 * vertex input must carry the scalar class the shader declared, in particular an
 * unsigned integer input must come out UINT, not the SINT the assembly used to
 * give every non-float scalar (the mismatch VUID-08733 reports at Location 6).
 * Modules are hand-assembled SPIR-V, mirroring {@link SpirvReflectionTest}'s Asm.
 */
class PackVertexFormatContractTest {

    /** Tiny SPIR-V assembler for test modules. */
    private static final class Asm {
        private final List<Integer> words = new ArrayList<>(
                List.of(0x07230203, 0x00010300, 0, 1000, 0));

        Asm op(int opcode, int... operands) {
            words.add(((operands.length + 1) << 16) | opcode);
            for (int operand : operands) {
                words.add(operand);
            }
            return this;
        }

        Asm opStr(int opcode, int firstOperand, String text) {
            List<Integer> operands = new ArrayList<>();
            operands.add(firstOperand);
            byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int total = bytes.length + 1;
            for (int i = 0; i < total; i += 4) {
                int word = 0;
                for (int b = 0; b < 4 && i + b < bytes.length; b++) {
                    word |= (bytes[i + b] & 0xFF) << (8 * b);
                }
                operands.add(word);
            }
            return op(opcode, operands.stream().mapToInt(Integer::intValue).toArray());
        }

        int[] build() {
            return words.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    private static final int OP_CAPABILITY = 17;
    private static final int OP_MEMORY_MODEL = 14;
    private static final int OP_ENTRY_POINT = 15;
    private static final int OP_NAME = 5;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_VARIABLE = 59;
    private static final int OP_DECORATE = 71;
    private static final int DECORATION_LOCATION = 30;

    /**
     * One vertex module with a float position, the Location 6 uint32 scalar of the
     * Q9 seat, a signed neighbour and one vector of each integer flavour.
     */
    private static int[] mixedVertexModule() {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, 1); // Shader
        asm.op(OP_MEMORY_MODEL, 0, 1); // Logical, GLSL450
        // OpEntryPoint: model=0, entry=4, name="main", interface = 5, 9, 10, 11, 12
        asm.words.add((10 << 16) | OP_ENTRY_POINT);
        asm.words.add(0);
        asm.words.add(4);
        asm.words.add(0x6E69616D); // "main"
        asm.words.add(0);
        asm.words.add(5);
        asm.words.add(9);
        asm.words.add(10);
        asm.words.add(11);
        asm.words.add(12);
        asm.opStr(OP_NAME, 5, "inPos");
        asm.opStr(OP_NAME, 9, "inData");
        asm.opStr(OP_NAME, 10, "inIndex");
        asm.opStr(OP_NAME, 11, "inCell");
        asm.opStr(OP_NAME, 12, "inOffset");
        asm.op(OP_DECORATE, 5, DECORATION_LOCATION, 0);
        asm.op(OP_DECORATE, 9, DECORATION_LOCATION, 6);
        asm.op(OP_DECORATE, 10, DECORATION_LOCATION, 7);
        asm.op(OP_DECORATE, 11, DECORATION_LOCATION, 8);
        asm.op(OP_DECORATE, 12, DECORATION_LOCATION, 9);
        asm.op(OP_TYPE_FLOAT, 20, 32);
        asm.op(OP_TYPE_VECTOR, 21, 20, 4); // vec4 float
        asm.op(OP_TYPE_INT, 25, 32, 0); // uint32
        asm.op(OP_TYPE_INT, 26, 32, 1); // int32
        asm.op(OP_TYPE_VECTOR, 27, 25, 3); // uvec3
        asm.op(OP_TYPE_VECTOR, 28, 26, 2); // ivec2
        asm.op(OP_TYPE_POINTER, 30, 1, 21);
        asm.op(OP_TYPE_POINTER, 34, 1, 25);
        asm.op(OP_TYPE_POINTER, 35, 1, 26);
        asm.op(OP_TYPE_POINTER, 36, 1, 27);
        asm.op(OP_TYPE_POINTER, 37, 1, 28);
        asm.op(OP_VARIABLE, 30, 5, 1);
        asm.op(OP_VARIABLE, 34, 9, 1);
        asm.op(OP_VARIABLE, 35, 10, 1);
        asm.op(OP_VARIABLE, 36, 11, 1);
        asm.op(OP_VARIABLE, 37, 12, 1);
        return asm.build();
    }

    @Test
    void reflectionKeepsIntegerSignednessPerInput() {
        List<SpirvReflection.InterfaceVariable> inputs =
                SpirvReflection.reflect(mixedVertexModule()).inputs();

        assertEquals(5, inputs.size());
        assertEquals(SpirvReflection.ScalarKind.FLOAT, inputs.get(0).scalarKind());
        assertTrue(inputs.get(0).floatingPoint());
        SpirvReflection.InterfaceVariable data = inputs.get(1);
        assertEquals(6, data.location());
        assertEquals("inData", data.name());
        assertEquals(SpirvReflection.ScalarKind.UNSIGNED_INT, data.scalarKind());
        assertFalse(data.floatingPoint());
        assertEquals(SpirvReflection.ScalarKind.SIGNED_INT, inputs.get(2).scalarKind());
        assertEquals(SpirvReflection.ScalarKind.UNSIGNED_INT, inputs.get(3).scalarKind());
        assertEquals(3, inputs.get(3).vectorWidth());
        assertEquals(SpirvReflection.ScalarKind.SIGNED_INT, inputs.get(4).scalarKind());
        assertEquals(2, inputs.get(4).vectorWidth());
    }

    @Test
    void vertexFormatMatchesTheDeclaredScalarClass() {
        List<SpirvReflection.InterfaceVariable> inputs =
                SpirvReflection.reflect(mixedVertexModule()).inputs();

        assertEquals(VK_FORMAT_R32G32B32A32_SFLOAT,
                PackPipelineFactory.vertexFormat(inputs.get(0)));
        // Location 6: the uint32 input whose SINT assembly VUID-08733 reported.
        assertEquals(VK_FORMAT_R32_UINT, PackPipelineFactory.vertexFormat(inputs.get(1)));
        assertEquals(VK_FORMAT_R32_SINT, PackPipelineFactory.vertexFormat(inputs.get(2)));
        assertEquals(VK_FORMAT_R32G32B32_UINT, PackPipelineFactory.vertexFormat(inputs.get(3)));
        assertEquals(VK_FORMAT_R32G32_SINT, PackPipelineFactory.vertexFormat(inputs.get(4)));
    }
}
