package org.soutalab.celtium.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.shader.DescriptorBindingPlan;
import org.soutalab.celtium.shader.compiler.PackSpirvCompiler;
import org.soutalab.celtium.vulkan.pack.SpirvReflection;
import org.soutalab.celtium.vulkan.shader.ModPushConstantLimit;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pack descriptor contract (PACK-DEVLOST-DIAGNOSIS-2026-11-30, F1): for every
 * program the pack compiler produces, the bindings its SPIR-V actually declares and
 * the bindings its descriptor plan declares are the SAME set. The executor builds
 * layouts from the plan and writes descriptors from the plan, so any SPIR-V binding
 * outside the plan is a descriptor that exists nowhere - the shape leg 6's
 * validation census caught (VUID-vkCreateGraphicsPipelines-07988 naming undeclared
 * set-0 bindings, VUID-vkCmdDrawIndirect-08114 at draw time) seconds before the
 * device was lost.
 *
 * <p>The program below carries the exact shapes that broke the contract: a region
 * member ({@code chunkOffset}) in the vertex stage and the per-frame standard
 * members in the fragment stage, with a uniform block far over the push limit. The
 * GLSM stage-1 extraction used to move those members into two extra bindings after
 * the program's own block; the plan never grew them.
 */
class PackDescriptorPlanContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            uniform vec3 chunkOffset;
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform() + vec4(chunkOffset.xy * 0.0, 0.0, 0.0);
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            uniform mat4 modelViewMatrix;
            uniform mat4 modelViewMatrixInverse;
            uniform mat4 projectionMatrix;
            uniform mat4 projectionMatrixInverse;
            uniform mat4 textureMatrix;
            uniform vec3 cameraPosition;
            uniform float customGain;
            varying vec2 texcoord;
            void main() {
                vec4 v = textureMatrix * vec4(texcoord, 0.0, 1.0);
                v = modelViewMatrix * v + vec4(cameraPosition * customGain, 0.0);
                v = modelViewMatrixInverse * v;
                v = projectionMatrix * v + projectionMatrixInverse * vec4(customGain);
                gl_FragData[0] = texture2D(gtexture, texcoord) * v;
            }
            """;

    @Test
    void planDeclaresExactlyTheBindingsTheSpirvDeclares() {
        ModPushConstantLimit.noteDevice(128);
        try {
            PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                    "gbuffers_terrain", TERRAIN_VSH, TERRAIN_FSH, null);
            assertNotNull(compiled);

            Set<Integer> planBindings = new TreeSet<>();
            for (DescriptorBindingPlan.Binding binding : compiled.bindings().bindings()) {
                planBindings.add(binding.binding());
            }
            Set<Integer> spirvBindings = new TreeSet<>();
            for (int[] words : new int[][]{
                    compiled.spirv().vertexWords(), compiled.spirv().fragmentWords()}) {
                for (SpirvReflection.DescriptorVariable variable
                        : SpirvReflection.reflect(words).descriptors()) {
                    spirvBindings.add(variable.binding());
                }
            }
            assertEquals(spirvBindings, planBindings,
                    "every SPIR-V descriptor binding must be declared by the plan "
                            + "(and the plan declares nothing the SPIR-V does not use)");
            assertTrue(planBindings.contains(1),
                    "the one uniform block rides at binding 1, after the one sampler");
        } finally {
            ModPushConstantLimit.forgetDeviceForTest();
        }
    }
}
