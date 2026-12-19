package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicReference;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

/**
 * GLSL splats one scalar: {@code vec4(0.0)}, {@code vec2(0.5)}, {@code ivec3(1)}. The const
 * directives (clear colours, compute work groups) and the custom-uniform functions required
 * the exact component count, so those forms were dropped or could not resolve. A wrong count
 * other than one is still refused, and mixed forms such as {@code vec4(vec3, float)} are not
 * part of this change.
 */
class VecSplatConstructorContractTest {

    private static ConstDirectiveParser.ConstDirective directive(ConstDirectiveParser.Type type, String key, String value) {
        return new ConstDirectiveParser.ConstDirective(type, key, value);
    }

    @Test
    void constVec4AndVec2DirectivesSplatASingleScalar() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector4f> clear = new AtomicReference<>();
        AtomicReference<Vector2f> two = new AtomicReference<>();
        holder.acceptConstVec4Directive("someClearColor", clear::set);
        holder.acceptConstVec2Directive("someScale", two::set);

        holder.processDirective(directive(ConstDirectiveParser.Type.VEC4, "someClearColor", "vec4(0.0)"));
        holder.processDirective(directive(ConstDirectiveParser.Type.VEC2, "someScale", "vec2(0.5)"));

        assertEquals(new Vector4f(0f, 0f, 0f, 0f), clear.get());
        assertEquals(new Vector2f(0.5f, 0.5f), two.get());
    }

    @Test
    void computeWorkGroupDirectivesSplatASingleScalar() {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(4)"));
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                directive(ConstDirectiveParser.Type.VEC2, "workGroupsRender", "vec2(0.5)"));

        assertEquals(new Vector3i(4, 4, 4), source.getWorkGroups());
        assertEquals(new Vector2f(0.5f, 0.5f), source.getWorkGroupRelative());
    }

    @Test
    void fullArityAndWrongCountsKeepTheirBehaviour() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector4f> clear = new AtomicReference<>();
        holder.acceptConstVec4Directive("someClearColor", clear::set);
        holder.processDirective(directive(ConstDirectiveParser.Type.VEC4, "someClearColor", "vec4(1.0, 0.5, 0.25, 0.0)"));
        assertEquals(new Vector4f(1f, 0.5f, 0.25f, 0f), clear.get());

        AtomicReference<Vector4f> bad = new AtomicReference<>();
        holder.acceptConstVec4Directive("badClearColor", bad::set);
        holder.processDirective(directive(ConstDirectiveParser.Type.VEC4, "badClearColor", "vec4(1.0, 0.5)"));
        holder.processDirective(directive(ConstDirectiveParser.Type.VEC4, "badClearColor", "vec4(1.0, 0.5, 0.25)"));
        assertNull(bad.get());
    }

    @Test
    void customUniformsAcceptSplatConstructors() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("vec2", "half2", "vec2(0.5)", true);
        builder.addVariable("vec3", "one3", "vec3(1.0)", true);
        builder.addVariable("vec4", "zero4", "vec4(0.25)", true);
        builder.addVariable("ivec3", "three3", "ivec3(3)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            int half = layout.fieldNamed("half2").orElseThrow().offsetBytes();
            assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, half), 1e-6f);
            assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, half + 4), 1e-6f);
            int one = layout.fieldNamed("one3").orElseThrow().offsetBytes();
            for (int i = 0; i < 3; i++) {
                assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, one + 4 * i), 1e-6f);
            }
            int zero = layout.fieldNamed("zero4").orElseThrow().offsetBytes();
            for (int i = 0; i < 4; i++) {
                assertEquals(0.25f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, zero + 4 * i), 1e-6f);
            }
            int three = layout.fieldNamed("three3").orElseThrow().offsetBytes();
            for (int i = 0; i < 3; i++) {
                assertEquals(3, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, three + 4 * i));
            }
        }
    }
}
